package de.ihreapotheken.sdk.client.nativescript

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.lifecycle.MutableLiveData
import androidx.navigation.NavOptionsBuilder
import de.ihreapotheken.sdk.integrations.api.IaSdk
import de.ihreapotheken.sdk.core.api.PresentationMode
import de.ihreapotheken.sdk.core.api.SdkFeatureProvider
import de.ihreapotheken.sdk.core.api.listener.HandlingDecision
import de.ihreapotheken.sdk.integrations.api.view.IaSdkActivity
import de.ihreapotheken.sdk.integrations.api.view.IaScreen
import de.ihreapotheken.sdk.ordering.OrderingModule
import de.ihreapotheken.sdk.pharmacy.PharmacyModule
import de.ihreapotheken.sdk.core.domain.model.EnvironmentType
import de.ihreapotheken.sdk.core.domain.session.PrerequisiteFlowConfiguration
import de.ihreapotheken.sdk.core.domain.model.sdk.SdkEvent
import de.ihreapotheken.sdk.core.api.listener.SdkEventListener
import de.ihreapotheken.sdk.apofinder.ApofinderModule
import de.ihreapotheken.sdk.integrations.api.IaSdkConfiguration
import de.ihreapotheken.sdk.core.api.listener.CheckoutListener
import de.ihreapotheken.sdk.core.api.listener.PharmacyConfigListener
import de.ihreapotheken.sdk.core.api.listener.PharmacyConfigResult
import de.ihreapotheken.sdk.core.api.listener.TransferPrescriptionEvent
import de.ihreapotheken.sdk.core.api.listener.TransferPrescriptionListener
import de.ihreapotheken.sdk.integrations.api.TransferPrescriptionRequest
import de.ihreapotheken.sdk.core.domain.model.prescription.ImagePrescription
import de.ihreapotheken.sdk.core.domain.model.prescription.PdfPrescription
import de.ihreapotheken.sdk.core.domain.model.prescription.PrescriptionInsuranceType
import de.ihreapotheken.sdk.core.domain.model.GuestUser
import de.ihreapotheken.sdk.core.ui.theme.IAUIConfiguration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

class IaSdk {
    private lateinit var sdkModule: IaSdk
    private var onboardingShouldBeShown: Boolean = false
    private var shouldFetchThemeFromRemote: Boolean = false

    fun configureIaSdk(onboardingShouldBeShown: Boolean, shouldFetchThemeFromRemote: Boolean) {
        this.onboardingShouldBeShown = onboardingShouldBeShown
        this.shouldFetchThemeFromRemote = shouldFetchThemeFromRemote
    }

    fun notifyJs(
        id: String,
        message: String,
        context: Context,
    ) {
        val intent = Intent(id)
        intent.putExtra("data", message)
        context.sendBroadcast(intent)
    }

    fun initIaSdk(
        applicationContext: Context,
        accessKey: String,
        clientId: String,
        serverEnvironmentId: String,
        analyticsEnabled: Boolean,
    ) {
        val channelId = "INIT_EVENT"
        sdkModule = IaSdk.register(
            OrderingModule,
            PharmacyModule,
            ApofinderModule,
        )
        val serverEnv = when (serverEnvironmentId) {
            "development" -> {
                EnvironmentType.DEV
            }
            "staging" -> {
                EnvironmentType.STAGING
            }
            "production" -> {
                EnvironmentType.PROD
            }
            else -> {
                EnvironmentType.STAGING
            }
        }
        sdkModule.init(
            context = applicationContext,
            apiKey = accessKey,
            clientId = clientId,
            configuration = IaSdkConfiguration(
                shouldFetchThemeFromRemote = shouldFetchThemeFromRemote,
                // The JS-side `initIaSdk` flag gates the SDK's crash-capture pipeline
                // (SdkCrashHandler install + ExitInfoCrashCollector + CrashReportUploader drain).
                // Off by default; demos and hosts that want crash reports must opt in. Since
                // AppSDK 2.9.1 that pipeline has its own `crashReportingEnabled` switch, which
                // defaults to true, so it is passed explicitly to keep crash capture opt-in.
                // `analyticsEnabled` now gates the SDK's analytics events instead.
                analyticsEnabled = analyticsEnabled,
                crashReportingEnabled = analyticsEnabled,
                // Both added in AppSDK 2.7.0 and enabled unconditionally so the demo exercises
                // them. iOS has no haptics toggle -- the feature ships there with no public
                // switch -- so only the mascot flag has an iOS counterpart in NSCIaSdk.swift.
                hapticFeedbackEnabled = true,
                uiConfiguration = IAUIConfiguration(
                    shouldShowMascotIllustrations = true,
                ),
                prerequisiteFlowConfiguration = PrerequisiteFlowConfiguration(
                    shouldRunLegal = true,
                    shouldRunOnboarding = onboardingShouldBeShown,
                ),
            ),
            environmentType = serverEnv,
            sdkEventListener = object : SdkEventListener {
                override fun onSdkEvent(event: SdkEvent) {
                    if (event is SdkEvent.InitStatus && event !is SdkEvent.InitStatus.Initializing) {
                        notifyJs(channelId, "success", applicationContext)
                    }
                    if (event is SdkEvent.InitError) {
                        notifyJs(channelId, event.message, applicationContext)
                    }
                }
            }
        )
    }

    fun setGuestUserData(
        context: Context,
        salutation: String,
        firstName: String,
        lastName: String,
        email: String,
        phoneNumberCountryCode: String?,
        phoneNumberWithoutCountryCode: String?,
    ) {
        val channelId = "SET_GUEST_DATA_EVENT"
        val guestUserData = GuestUser(
            salutation,
            firstName,
            lastName,
            email,
            if (phoneNumberCountryCode != null) {
                phoneNumberCountryCode.toIntOrNull() ?: 49
            } else {
                null
            },
            phoneNumberWithoutCountryCode,
        )
        sdkModule.setUserData(
            guestUserData
        )
        notifyJs(channelId, "success", context)
    }

    /**
     * Data class to hold a user's address in [PersonalData].
     */
    data class SignatureCodes(
        val iaOrderCode: String,
        val hostOrderCode: String,
    )

    /**
     * Property holding the value of the [orderSignatureListener].
     */
    var orderSignatures: MutableLiveData<SignatureCodes?> = MutableLiveData<SignatureCodes?>(null)

    /**
     * Notifier implemented for receiving value updates on order IDs with prescription transfer completion.
     */
    val orderSignaturesListener: MutableLiveData<SignatureCodes?> by lazy {
        orderSignatures
    }

    /**
     * Forwards a collection of prescriptions with the ia.de backend service.
     *
     * Reports back to JS exactly once: success when the prescriptions are in the cart, or an error
     * message when the transfer fails, can't start, or its screen is closed before it finishes.
     */
    fun transferPrescriptions(
        context: Context,
        images: List<ByteArray>?,
        pdfs: List<ByteArray>?,
        codes: List<String>?,
        orderId: String?,
    ) {
        val channelId = "TRANSFER_PRESCRIPTIONS_EVENT"
        val activity = context as Activity
        if (SdkFeatureProvider.orderingFeatureProvider == null) {
            // The SDK would only show a "not included in your subscription" message and never report back.
            notifyJs(channelId, "Ordering isn't available. Is the ordering module registered and entitled?", context)
            return
        }
        sdkModule.ordering.deleteCart()
        IaSdk.ordering.setCheckoutListener(
            object : CheckoutListener {
                override fun onCheckoutCompleted(hostOrderId: String, sdkOrderId: String) {
                    orderSignatures.value = SignatureCodes(
                        iaOrderCode = sdkOrderId,
                        hostOrderCode = hostOrderId,
                    )
                }
            }
        )

        // The SDK can report several outcomes, but the JS promise settles once.
        val hasReplied = AtomicBoolean(false)
        lateinit var transferScreenWatcher: TransferScreenWatcher
        fun reply(message: String) {
            transferScreenWatcher.stop()
            sdkModule.ordering.setCartListener(null)
            if (!hasReplied.getAndSet(true)) notifyJs(channelId, message, context)
        }
        // Closing the transfer screen, during the prerequisites or the upload, cancels the transfer
        // without a listener event.
        transferScreenWatcher = TransferScreenWatcher(activity.application) {
            reply("The transfer screen was closed before the transfer finished.")
        }

        val isStarted = sdkModule.ordering.transferPrescriptions(
            context = activity,
            transferPrescriptionRequest = TransferPrescriptionRequest(
                images?.map { ImagePrescription(it) },
                pdfs?.map { PdfPrescription(PrescriptionInsuranceType.PRIVATE, it) },
                codes,
                orderId,
            ),
            transferPrescriptionListener = object : TransferPrescriptionListener {
                override fun onTransferPrescriptionEvent(event: TransferPrescriptionEvent): HandlingDecision {
                    if (event is TransferPrescriptionEvent.Loading) {
                        // In full flow the SDK reports no success: it opens the cart, which reports
                        // the updated cart.
                        sdkModule.ordering.setCartListener { _, _, _ -> reply("success") }
                    }
                    if (event is TransferPrescriptionEvent.Success) {
                        reply("success")
                    }
                    if (event is TransferPrescriptionEvent.Failed) {
                        reply(event.errorMessage)
                    }
                    return HandlingDecision.PERFORM_DEFAULT
                }
            },
            presentationMode = PresentationMode.FULL_FLOW,
        )
        // The SDK returns false without calling the listener, for example before it's initialized.
        if (!isStarted) {
            reply("The SDK couldn't start the prescription transfer. Is it initialized?")
        }
    }

    /**
     * Watches the first SDK screen that opens after it's created, the prescription transfer's, and
     * calls [onClosed] when that screen closes for good. A screen recreated after a configuration
     * change is watched again.
     */
    private class TransferScreenWatcher(
        private val application: Application?,
        private val onClosed: () -> Unit,
    ) : Application.ActivityLifecycleCallbacks {
        private var transferScreen: Activity? = null

        init {
            application?.registerActivityLifecycleCallbacks(this)
        }

        fun stop() {
            application?.unregisterActivityLifecycleCallbacks(this)
            transferScreen = null
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
            if (transferScreen == null && activity.javaClass.name.startsWith("de.ihreapotheken.sdk.")) {
                transferScreen = activity
            }
        }

        override fun onActivityDestroyed(activity: Activity) {
            if (activity !== transferScreen) return
            transferScreen = null
            if (activity.isFinishing) {
                stop()
                onClosed()
            }
        }

        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    }

    fun startDashboardActivity(
        context: Context,
    ) {
        IaSdkActivity.start(
            context,
            IaScreen.StartScreen,
        )
    }

    fun finishAllActivities() {
        IaSdkActivity.finishAllActivities()
    }

    fun logout(
        context: Context,
    ) {
        val channelId = "LOGOUT_EVENT"

        val success = sdkModule.clearAllData()
        if (success) {
            notifyJs(channelId, "success", context)
        } else {
            notifyJs(channelId, "Failed to logout.", context)
        }
    }

    fun transferSDKv1UserData(
        context: Context,
    ) {
        val channelId = "TRANSFER_SDK_V1_USER_DATA_EVENT"
        IaSdk.transferSDKv1UserData(context)
        notifyJs(channelId, "success", context)
    }

    fun setPharmacyId(
        context: Context,
        pharmacyId: String,
    ) {
        val channelId = "SET_PHARMACY_ID_EVENT"
        sdkModule.pharmacy.setPharmacyId(
            pharmacyId,
            object : PharmacyConfigListener {
                override fun onPharmacyConfigResult(result: PharmacyConfigResult) {
                    if (result is PharmacyConfigResult.NotInitialized
                        || result is PharmacyConfigResult.ValidationFailed) {
                        notifyJs(channelId, "Setting pharmacy ID failed: $result", context)
                    } else {
                        notifyJs(channelId, "success", context)
                    }
                }
            }
        )
    }

    fun clearCart(
        context: Context,
    ) {
        val channelId = "CLEAR_CART_EVENT"

        val success = sdkModule.ordering.deleteCart()
        if (success) {
            notifyJs(channelId, "success", context)
        } else {
            notifyJs(channelId, "Error clearing cart.", context)
        }
    }

    fun clearPharmacy(
        context: Context,
    ) {
        val channelId = "CLEAR_PHARMACY_EVENT"

        CoroutineScope(Dispatchers.Main).launch {
            try {
                sdkModule.pharmacy.clearPharmacyId()
                sdkModule.ordering.deleteCart()
                notifyJs(channelId, "success", context)
            } catch (e: Exception) {
                notifyJs(channelId, e.message ?: "Error clearing pharmacy.", context)
            }
        }
    }
}
