#!/usr/bin/env bash
# Build the native IA SDKs from a chosen branch and point THIS NativeScript wrapper
# at those local builds. Used by .github/workflows/native-from-branch.yml.
#
# Android: SDK modules → runner mavenLocal at NATIVE_VERSION; ANDROID_APPSDK_VERSION
#   pinned in packages/ia-sdk/.env (include.gradle consults mavenLocal() first).
# iOS: builds versioned XCFrameworks + local SwiftPM package (scripts/ci/stage-ios-sdk.sh);
#   nativescript.config.ts links it when IA_LOCAL_SPM_PATH is set. The path is
#   exported to $GITHUB_ENV so the `ns build ios` step picks it up.
set -euo pipefail
cd "$(dirname "$0")/../.."
WRAPPER="$PWD"
SDK_ENV="$WRAPPER/packages/ia-sdk/.env"   # NativeScript keeps versions here, not at root

PLATFORM="${PLATFORM:-all}"
DEV_ANDROID_DIR="${DEV_ANDROID_DIR:-$WRAPPER/../IA-SDK-Dev-Android}"
DEV_IOS_DIR="${DEV_IOS_DIR:-$WRAPPER/../IA-SDK-dev-ios}"
NATIVE_VERSION="${NATIVE_VERSION:-$(scripts/ci/native-version.sh)}"
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"

say() { printf '\n\033[1m==> %s\033[0m\n' "$*"; }
sedi() { if sed --version >/dev/null 2>&1; then sed -i "$@"; else sed -i '' "$@"; fi; }
set_env_var() {  # KEY VALUE FILE
  local key="$1" val="$2" f="$3"; touch "$f"
  if grep -q "^${key}=" "$f"; then sedi -E "s|^${key}=.*|${key}=\"${val}\"|" "$f"
  else echo "${key}=\"${val}\"" >> "$f"; fi
}
export_ci() { [ -n "${GITHUB_ENV:-}" ] && echo "$1=$2" >> "$GITHUB_ENV" || true; }

build_android() {
  [ -d "$DEV_ANDROID_DIR" ] || { echo "::error::DEV_ANDROID_DIR not found: $DEV_ANDROID_DIR"; exit 1; }
  say "Android: building SDK $NATIVE_VERSION → mavenLocal"
  sedi -E "s/^versionName=.*/versionName=$NATIVE_VERSION/" "$DEV_ANDROID_DIR/version.props"
  ( cd "$DEV_ANDROID_DIR" && ./gradlew --no-daemon publishToMavenLocal -x :app:assembleRelease )
  set_env_var ANDROID_APPSDK_VERSION "$NATIVE_VERSION" "$SDK_ENV"
  say "Android: wrapper pinned to ANDROID_APPSDK_VERSION=$NATIVE_VERSION"
}

build_ios() {
  [ -d "$DEV_IOS_DIR" ] || { echo "::error::DEV_IOS_DIR not found: $DEV_IOS_DIR"; exit 1; }
  local sha stage
  sha="$(git -C "$DEV_IOS_DIR" rev-parse --short HEAD)"
  stage="$HOME/.cache/ia-native/ios/$sha"
  if [ -f "$stage/VERSION" ]; then
    say "iOS: reusing cached XCFrameworks ($(cat "$stage/VERSION")) from $sha, labeling $NATIVE_VERSION"
  else
    say "iOS: building XCFrameworks $NATIVE_VERSION from $sha"
    DEV_IOS_DIR="$DEV_IOS_DIR" NATIVE_VERSION="$NATIVE_VERSION" STAGE="$stage" \
      bash scripts/ci/stage-ios-sdk.sh
  fi
  # The cache is keyed by the dev-ios commit, so its compiled XCFrameworks (and the
  # version-agnostic binary SwiftPM package) are the same build whatever timestamp
  # first populated it. Re-stamp the version-bearing bits (podspecs + marker) to THIS
  # run's version so the iOS SDK label matches Android's for the same run.
  local cached_ver esc_ver ps
  cached_ver="$(cat "$stage/VERSION" 2>/dev/null || true)"
  if [ -n "$cached_ver" ] && [ "$cached_ver" != "$NATIVE_VERSION" ]; then
    esc_ver="$(printf '%s' "$cached_ver" | sed 's/[][\.*^$/]/\\&/g')"
    for ps in "$stage"/pods/*/*.podspec; do
      [ -f "$ps" ] && sedi -E "s/$esc_ver/$NATIVE_VERSION/g" "$ps"
    done
    echo "$NATIVE_VERSION" > "$stage/VERSION"
    say "iOS: re-stamped cached stage $cached_ver -> $NATIVE_VERSION"
  fi
  set_env_var IOS_APPSDK_VERSION "$NATIVE_VERSION" "$SDK_ENV"
  export_ci IA_LOCAL_SPM_PATH "$stage/ReleaseRepo"
  say "iOS: nativescript.config.ts will link local SwiftPM from $stage/ReleaseRepo (IA_LOCAL_SPM_PATH)"
  echo "IA_LOCAL_SPM_PATH=$stage/ReleaseRepo"
}

echo "Wrapper: $WRAPPER | Platform: $PLATFORM | Version: $NATIVE_VERSION"
case "$PLATFORM" in
  all) build_android; build_ios ;;
  android) build_android ;;
  ios) build_ios ;;
  *) echo "::error::PLATFORM must be all|android|ios"; exit 1 ;;
esac
say "Done. Native SDK $NATIVE_VERSION wired into the wrapper."
