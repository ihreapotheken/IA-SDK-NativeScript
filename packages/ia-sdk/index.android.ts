import { IaSdkBase, OrderCodes, OrderSignatureListener } from './types';
import { Application, Utils } from '@nativescript/core';

/**
 * Calls [completionHandler] with the next result the native side broadcasts on [channel].
 *
 * A receiver left over from an earlier call is replaced first: NativeScript would keep it
 * registered alongside the new one, and its stale callback would then unregister the new one
 * before it hears the result.
 */
function listenOnce(channel: string, completionHandler: (e: any) => void): void {
  Application.android.unregisterBroadcastReceiver(channel);
  Application.android.registerBroadcastReceiver(channel, (context, intent) => {
    const message = intent.getStringExtra('data');
    Application.android.unregisterBroadcastReceiver(channel);
    setTimeout(() => {
      completionHandler(message);
    }, 0);
  });
}

export class IaSdkAndroid extends IaSdkBase {
  private static _instance: IaSdkAndroid | null = null;

  private constructor() {
    super();
    const observer = new androidx.lifecycle.Observer({
      onChanged: (codes: de.ihreapotheken.sdk.client.nativescript.IaSdk.SignatureCodes | null) => {
        if (codes != null) {
          this.iaSdk.finishAllActivities();
          this.signatureListener.value = new OrderCodes(codes.getIaOrderCode(), codes.getHostOrderCode());
        }
      },
    });
    this.iaSdk.getOrderSignaturesListener().observeForever(observer);
  }

  public static get instance(): IaSdkAndroid {
    if (!IaSdkAndroid._instance) {
      IaSdkAndroid._instance = new IaSdkAndroid();
    }
    return IaSdkAndroid._instance;
  }

  iaSdk = new de.ihreapotheken.sdk.client.nativescript.IaSdk();

  configureIaSdk(options: { onboardingShouldBeShown?: boolean; shouldFetchThemeFromRemote?: boolean }): void {
    (this.iaSdk as any).configureIaSdk(options.onboardingShouldBeShown ?? false, options.shouldFetchThemeFromRemote ?? false);
  }

  initIaSdk(accessKey: string, clientId: string, serverEnvironment: string, analyticsEnabled: boolean, completionHandler: (e: any) => void): void {
    listenOnce('INIT_EVENT', completionHandler);
    // Cast: typings still describe the pre-`analyticsEnabled` 4-arg overload; the Kotlin
    // side accepts the 5th arg. NS dispatches via JNI at runtime.
    (this.iaSdk as any).initIaSdk(Utils.android.getCurrentActivity(), accessKey, clientId, serverEnvironment, analyticsEnabled);
  }

  setGuestUserData(salutation: IaSdkBase.Salutation, firstName: string, lastName: string, email: string, phoneNumberCountryCode: number, phoneNumberWithoutCountryCode: number, completionHandler: (e: any) => void): void {
    listenOnce('SET_GUEST_DATA_EVENT', completionHandler);
    this.iaSdk.setGuestUserData(Utils.android.getCurrentActivity(), salutation, firstName, lastName, email, phoneNumberCountryCode.toString(), phoneNumberWithoutCountryCode.toString());
  }

  transferPrescriptions(images: Array<string> | null, pdfs: Array<string> | null, codes: Array<String> | null, orderId: string | null, completionHandler: (e: any) => void): void {
    listenOnce('TRANSFER_PRESCRIPTIONS_EVENT', completionHandler);
    const imagesArrayList = new java.util.ArrayList();
    for (const imageBase64 of images ?? []) {
      const bytes = android.util.Base64.decode(imageBase64, android.util.Base64.DEFAULT);
      imagesArrayList.add(bytes);
    }
    const pdfsArrayList = new java.util.ArrayList();
    for (const pdfBase64 of pdfs ?? []) {
      const bytes = android.util.Base64.decode(pdfBase64, android.util.Base64.DEFAULT);
      pdfsArrayList.add(bytes);
    }
    const codesArrayList = new java.util.ArrayList();
    for (const codeList of codes ?? []) {
      codesArrayList.add(codeList);
    }
    this.iaSdk.transferPrescriptions(Utils.android.getCurrentActivity(), imagesArrayList, pdfsArrayList, codesArrayList, orderId);
  }

  startDashboardActivity(completionHandler: (e: any) => void): void {
    this.iaSdk.startDashboardActivity(Utils.android.getCurrentActivity());
    completionHandler('success');
  }

  finishAllActivities(completionHandler: (e: any) => void): void {
    this.iaSdk.finishAllActivities();
    completionHandler('success');
  }

  logout(completionHandler: (e: any) => void): void {
    listenOnce('LOGOUT_EVENT', completionHandler);
    this.iaSdk.logout(Utils.android.getCurrentActivity());
  }

  transferSDKv1UserData(completionHandler: (e: any) => void): void {
    listenOnce('TRANSFER_SDK_V1_USER_DATA_EVENT', completionHandler);
    this.iaSdk.transferSDKv1UserData(Utils.android.getCurrentActivity());
  }

  setPharmacyId(pharmacyId: string, completionHandler: (e: any) => void): void {
    listenOnce('SET_PHARMACY_ID_EVENT', completionHandler);
    this.iaSdk.setPharmacyId(Utils.android.getCurrentActivity(), pharmacyId);
  }

  clearCart(completionHandler: (e: any) => void): void {
    listenOnce('CLEAR_CART_EVENT', completionHandler);
    this.iaSdk.clearCart(Utils.android.getCurrentActivity());
  }

  clearPharmacy(completionHandler: (e: any) => void): void {
    listenOnce('CLEAR_PHARMACY_EVENT', completionHandler);
    this.iaSdk.clearPharmacy(Utils.android.getCurrentActivity());
  }

  signatureListener = new OrderSignatureListener();

  get orderSignatureListener(): OrderSignatureListener {
    return this.signatureListener;
  }
}
