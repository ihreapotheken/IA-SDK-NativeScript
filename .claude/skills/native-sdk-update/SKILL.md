---
name: native-sdk-update
description: Update the NativeScript plugin to a new native ia.de AppSDK version (Android + iOS) on its own branch. Bumps ANDROID_APPSDK_VERSION/IOS_APPSDK_VERSION in packages/ia-sdk/.env, tests against the newest published or pre-release (beta/rc) native build of that version, adapts the plugin to the native public API changes, builds the demo app on both platforms and commits. Use when asked to update, bump or move the plugin to a native SDK version. The "Native SDK update (agent)" workflow runs it on the self-hosted runner.
---

# Native SDK update

Moves the plugin to native AppSDK `VERSION` (e.g. `2.11.0`). It ships with the plain
`VERSION` in `packages/ia-sdk/.env`, but is tested against the newest native build of that
version, which is usually still a beta or release candidate. Its public API is the one the
plugin will ship with, so every API change must be handled now, not after the stable release.

## Inputs

- `VERSION` — target native version, `MAJOR.MINOR.PATCH`.
- Optional: the Android / iOS build to test against (a published version, or a ref in
  IA-SDK-Dev-Android / IA-SDK-Dev-iOS). Default: the newest build of `VERSION`.

In CI (`NATIVE_SDK_UPDATE_CI=1`) the workflow has already done steps 1–3 and exported:
`NATIVE_SDK_VERSION`, `NATIVE_SDK_PREVIOUS_VERSION`, `ANDROID_TEST_VERSION`/`_MODE`/`_REF`,
`IOS_TEST_VERSION`/`_MODE`/`_REF`, `DEV_ANDROID_DIR`, `DEV_IOS_DIR`,
`NATIVE_SDK_UPDATE_REPORT` and, for a local iOS build, `IA_LOCAL_SPM_PATH`. Start at step 4
and don't redo the earlier steps.

## Rules

- Never commit the test pins: the committed `packages/ia-sdk/.env` has
  `ANDROID_APPSDK_VERSION="VERSION"` and `IOS_APPSDK_VERSION="VERSION"`; the beta/rc/local
  versions live only in the working tree.
- Never commit `apps/demo/.secrets`, keystores, `key.properties`, build output
  (`platforms/`, `ia_sdk.aar`) or anything with a local path (`/Users/…`, `.cache/ia-native`).
  Stage files by path, never `git add -A` / `git add .`.
- Never push, open PRs or create tags; the workflow (or the developer) does that.
- Never print secrets or environment variables holding them.
- Run commands in the foreground and wait for them, builds included. In CI the run ends as
  soon as you end your turn, so finish every step first.
- Never publish a native build to mavenLocal under a plain release version such as `2.11.0`;
  local builds use the pre-release label (`2.11.0-rc.2`) or `VERSION-local.<sha>`. A fake
  `2.11.0` in `~/.m2` would shadow the real artifact later.
- The plugin mirrors the native SDKs; don't add behavior they don't have.

## Steps

1. **Branch.** From an up-to-date `develop`: `git switch -c chore/native-sdk-VERSION`.
   If that branch exists from an earlier attempt, start `chore/native-sdk-VERSION+N` (next
   free `N`) from `develop` instead; it supersedes the earlier one. Note the previous version from `packages/ia-sdk/.env`.
2. **Bump and commit `packages/ia-sdk/.env`.** Set both variables to `"VERSION"` and commit
   (`Native AppSDK VERSION`).
3. **Pick and wire the test builds** (working tree only):
   - `GH_TOKEN=… python3 scripts/ci/resolve-native-versions.py VERSION [--android X] [--ios Y]`
     prints `*_mode`, `*_version`, `*_ref` per platform.
   - `mode=published`: set that platform's variable in `packages/ia-sdk/.env` to `*_version`.
   - `mode=build`: check out the native repo at `*_ref`, then
     `PLATFORM=android|ios NATIVE_VERSION=<*_version> DEV_ANDROID_DIR=… DEV_IOS_DIR=… bash scripts/ci/build-native.sh`.
     It publishes Android to mavenLocal and pins `.env`; for iOS it stages a local SwiftPM
     package and prints `IA_LOCAL_SPM_PATH`, which `ns build ios` needs in the environment.
     The Android build needs the `STRAPI_*` / `CARDLINK_*` secrets in the environment
     (placeholders are enough to compile).
4. **Find the native API changes** between `NATIVE_SDK_PREVIOUS_VERSION` and the test refs.
   The native checkouts have the version tags (`git fetch --tags` if needed).
   - Android (`DEV_ANDROID_DIR`): `git diff <prev>..<ref> -- '*/api/*' '*/src/main/*/domain/model/*'`
     and the `changelog/*.md` fragments added in that range. The host-facing API is mostly
     `integrations/.../api/IaSdk.kt`, `IaSdkConfiguration`, `QaConfiguration`, listeners and
     the feature providers.
   - iOS (`DEV_IOS_DIR`): `git diff <prev>..<ref>` of the `public`/`open` declarations in
     IACore, IAIntegrations and the feature modules (skip tests, mocks and SwiftUI internals),
     `IACore/IACore/IASDK/`, and the IA-SDK-iOS `CHANGELOG.md` once the version is stable.
   - List every removed, renamed or re-typed symbol, and every new host-facing API.
5. **Adapt the plugin.**
   - Removed or renamed APIs that the native bridge uses
     (`packages/ia-sdk/platforms/android/java/.../IaSdk.kt`,
     `packages/ia-sdk/platforms/ios/src/NSCIaSdk.swift`): switch to the replacement, keep the
     TypeScript API (`packages/ia-sdk/*.ts`) unchanged where possible, and note anything that
     has to change.
   - New host-facing native API in an area the plugin already proxies (a new `IaSdk`
     method, configuration option, callback): add it to the bridge and the TypeScript API on
     both platforms where the native SDKs have it. A member only one SDK has is documented
     as iOS-only / Android-only.
   - If the TypeScript code calls native classes directly, regenerate the typings
     (`scripts/generate-typings.sh`) only when they are missing the new API.
   - Update `packages/ia-sdk/README.md` for any changed behavior.
6. **Build the demo app on both platforms** and fix until both pass (`npm install` first):
   - Android: `rm -f packages/ia-sdk/platforms/android/ia_sdk.aar` (otherwise the CLI reuses
     the plugin AAR compiled against the old SDK), then `cd apps/demo && ns build android`
   - iOS: `cd apps/demo && ns build ios --for-device=false` (needs the `xcodeproj` gem)
   - If a build fails because of the native SDK itself (not the plugin), stop and report it.
7. **Commit** the code changes by path, with messages like the repo's history
   (e.g. `fix: align wrapper with native 2.11.0 API`). The committed `.env` must still hold
   `VERSION` (check `git show HEAD:packages/ia-sdk/.env`).
8. **Report.** Write Markdown to `$NATIVE_SDK_UPDATE_REPORT` (default
   `native-sdk-update-report.md` in the system temp dir, never inside the repo):
   - the target version and the builds tested against (`*_version`, `*_mode`, `*_ref`);
   - the native API changes found, and for each, what the plugin does about it (or why
     nothing is needed);
   - the build results per platform;
   - open points for the reviewer (native bugs, APIs not proxied on purpose, follow-ups).
