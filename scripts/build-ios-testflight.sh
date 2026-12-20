#!/usr/bin/env bash
set -euo pipefail

REPO_ROOT=$(cd "$(dirname "$0")/.." && pwd)
APP_DIR="$REPO_ROOT/apps/ios/TraVerseApp"
NATIVE_WRAPPER_DIR="$REPO_ROOT/apps/ios/SimulatorHost/Native"
CACHE_DIR="${TRAVERSE_IOS_BUILD_CACHE:-$HOME/.cache/traverse/ios-build}"

UNSIGNED=0
TEAM_ID="${TRAVERSE_IOS_TEAM_ID:-}"
BUNDLE_ID="${TRAVERSE_IOS_BUNDLE_ID:-com.iiiivaska.TraVerse}"
MARKETING_VERSION="${TRAVERSE_IOS_MARKETING_VERSION:-1.0.0}"
BUILD_NUMBER="${TRAVERSE_IOS_BUILD_NUMBER:-2}"
PROVISIONING_PROFILE_UUID="${TRAVERSE_IOS_PROVISIONING_PROFILE_UUID:-}"
PROVISIONING_PROFILE_NAME="${TRAVERSE_IOS_PROVISIONING_PROFILE_NAME:-}"
LIVE_ACTIVITY_PROFILE_SPECIFIER="${TRAVERSE_IOS_LIVE_ACTIVITY_PROFILE_SPECIFIER:-}"
CODE_SIGN_IDENTITY="${TRAVERSE_IOS_CODE_SIGN_IDENTITY:-}"
MANUAL_SIGNING=0
CDN_URL="${TRAVERSE_REGION_PACK_CDN_URL:-https://pub-6cadd738390a47a6b63ecbd2a703a593.r2.dev}"
REVENUECAT_KEY="${TRAVERSE_REVENUECAT_IOS_KEY:-}"
SENTRY_DSN="${TRAVERSE_SENTRY_EU_DSN:-}"
DEBUG_BUILD=0
OUTPUT_DIR=""

VALHALLA_VERSION="0.6.6"
VALHALLA_ZIP_URL="https://github.com/Rallista/valhalla-mobile/releases/download/${VALHALLA_VERSION}/valhalla-wrapper.xcframework.zip"
VALHALLA_ZIP_SHA256="b28e73f6d314fa7fea9f27f1ce8683867f3afec920411d35dddeb8419bbc5518"
TZDATA_URL="https://raw.githubusercontent.com/Rallista/valhalla-mobile/${VALHALLA_VERSION}/apple/Sources/Valhalla/SupportData/tzdata.tar"
TZDATA_SHA256="0d28b24fbbe940be9e0522086358ba74a438e4d81d2da4a2d290db929b7a8649"
GRADLE_VERSION="8.13"
GRADLE_ZIP_URL="https://services.gradle.org/distributions/gradle-${GRADLE_VERSION}-bin.zip"
GRADLE_ZIP_SHA256="20f1b1176237254a6fc204d8434196fa11a4cfb387567519c61556e8710aed78"
TEMURIN_JDK21_ARM64_URL="https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.13.1%2B2/OpenJDK21U-jdk_aarch64_mac_hotspot_21.0.13.1_2.tar.gz"
TEMURIN_JDK21_ARM64_SHA256="48067f2b7c958ed104a9d8a5749be7d25220b0a356b4d2d1bcfaab3e16ad0b14"

usage() {
  cat <<'EOF'
Usage: ./scripts/build-ios-testflight.sh [options]

Options:
  --unsigned                            Build unsigned iphoneos arm64 .xcarchive (compile/link/bundle verification)
  --team-id <TEAM_ID>                   Build signed .xcarchive and export TestFlight .ipa for App Store Connect
  --bundle-id <ID>                      Bundle identifier (default: com.iiiivaska.TraVerse)
  --marketing-version <V>               CFBundleShortVersionString / MARKETING_VERSION (default: 1.0.0)
  --build-number <N>                    CFBundleVersion / CURRENT_PROJECT_VERSION (default: 2)
  --provisioning-profile-uuid <UUID>    Manual signing: provisioning profile UUID (auto-resolves Name if installed)
  --provisioning-profile-name <NAME>    Manual signing: provisioning profile Name (auto-resolves UUID if installed)
  --live-activity-provisioning-profile <NAME_OR_UUID>
                                        Manual signing: Live Activity (.LiveActivity) provisioning profile Name or UUID (auto-resolved if installed)
  --code-sign-identity <IDENTITY>       Manual signing: signing certificate identity (default: Apple Distribution)
  --cdn-url <URL>                       TRAVERSE_REGION_PACK_CDN_URL (default: live R2 Moscow catalog)
  --revenuecat-key <KEY>                TRAVERSE_REVENUECAT_IOS_KEY (default: empty -> safe Free fallback)
  --sentry-dsn <DSN>                    TRAVERSE_SENTRY_EU_DSN (default: empty -> local spool only)
  --debug                               Build Debug KMP framework & Debug configuration instead of Release
  --output-dir <DIR>                    Output directory for .xcarchive / .ipa (default: $CACHE_DIR/out)
  -h, --help                            Show this help
EOF
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --unsigned)
      UNSIGNED=1
      shift
      ;;
    --team-id)
      TEAM_ID="${2:?Missing value for --team-id}"
      shift 2
      ;;
    --bundle-id)
      BUNDLE_ID="${2:?Missing value for --bundle-id}"
      shift 2
      ;;
    --marketing-version)
      MARKETING_VERSION="${2:?Missing value for --marketing-version}"
      shift 2
      ;;
    --build-number)
      BUILD_NUMBER="${2:?Missing value for --build-number}"
      shift 2
      ;;
    --provisioning-profile-uuid)
      PROVISIONING_PROFILE_UUID="${2:?Missing value for --provisioning-profile-uuid}"
      MANUAL_SIGNING=1
      shift 2
      ;;
    --provisioning-profile-name)
      PROVISIONING_PROFILE_NAME="${2:?Missing value for --provisioning-profile-name}"
      MANUAL_SIGNING=1
      shift 2
      ;;
    --live-activity-provisioning-profile)
      LIVE_ACTIVITY_PROFILE_SPECIFIER="${2:?Missing value for --live-activity-provisioning-profile}"
      MANUAL_SIGNING=1
      shift 2
      ;;
    --code-sign-identity)
      CODE_SIGN_IDENTITY="${2:?Missing value for --code-sign-identity}"
      MANUAL_SIGNING=1
      shift 2
      ;;
    --cdn-url)
      CDN_URL="${2:?Missing value for --cdn-url}"
      shift 2
      ;;
    --revenuecat-key)
      REVENUECAT_KEY="${2-}"
      shift 2
      ;;
    --sentry-dsn)
      SENTRY_DSN="${2-}"
      shift 2
      ;;
    --debug)
      DEBUG_BUILD=1
      shift
      ;;
    --output-dir)
      OUTPUT_DIR="${2:?Missing value for --output-dir}"
      shift 2
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      echo "Unknown option: $1" >&2
      usage >&2
      exit 1
      ;;
  esac
done

if [[ -n "$PROVISIONING_PROFILE_UUID" || -n "$PROVISIONING_PROFILE_NAME" || -n "$LIVE_ACTIVITY_PROFILE_SPECIFIER" || -n "$CODE_SIGN_IDENTITY" ]]; then
  MANUAL_SIGNING=1
fi

if [[ ! "$BUILD_NUMBER" =~ ^[0-9]+(\.[0-9]+){0,2}$ ]]; then
  echo "error: invalid --build-number '$BUILD_NUMBER' (expected digits, e.g. 2 or 42)" >&2
  exit 1
fi

if [[ ! "$MARKETING_VERSION" =~ ^[0-9]+(\.[0-9]+){1,2}$ ]]; then
  echo "error: invalid --marketing-version '$MARKETING_VERSION' (expected SemVer, e.g. 1.0.0)" >&2
  exit 1
fi

if [[ "$UNSIGNED" -eq 0 && "$MANUAL_SIGNING" -eq 1 ]]; then
  if [[ -z "$CODE_SIGN_IDENTITY" ]]; then
    CODE_SIGN_IDENTITY="Apple Distribution"
  fi
  if [[ -z "$PROVISIONING_PROFILE_UUID" && -z "$PROVISIONING_PROFILE_NAME" ]]; then
    echo "error: manual signing requires --provisioning-profile-uuid or --provisioning-profile-name" >&2
    usage >&2
    exit 1
  fi
  # Auto-resolve missing UUID/Name/TeamID and .LiveActivity profile from installed mobileprovision files when available.
  RESOLVED_PROFILE_META="$(python3 - "$PROVISIONING_PROFILE_UUID" "$PROVISIONING_PROFILE_NAME" "$LIVE_ACTIVITY_PROFILE_SPECIFIER" "$BUNDLE_ID" "$TEAM_ID" <<'PY'
import glob, os, plistlib, subprocess, sys

want_uuid, want_name, want_live_spec, bundle_id, want_team = sys.argv[1:6]
profiles_dir = os.path.expanduser(
    os.environ.get("TRAVERSE_PROVISIONING_PROFILES_DIR", "~/Library/MobileDevice/Provisioning Profiles")
)

def load_profile(path):
    res = subprocess.run(["security", "cms", "-D", "-i", path], capture_output=True, check=False)
    if res.returncode != 0:
        return None
    try:
        return plistlib.loads(res.stdout)
    except Exception:
        return None

all_profiles = []
if os.path.isdir(profiles_dir):
    for p in sorted(glob.glob(os.path.join(profiles_dir, "*.mobileprovision"))):
        data = load_profile(p)
        if isinstance(data, dict):
            all_profiles.append(data)

matched = None
if want_uuid:
    for data in all_profiles:
        if str(data.get("UUID", "")) == want_uuid:
            matched = data
            break
if matched is None and want_name:
    for data in all_profiles:
        if str(data.get("Name", "")) == want_name:
            matched = data
            break

out_uuid = want_uuid
out_name = want_name
out_team = want_team
if matched:
    out_uuid = out_uuid or str(matched.get("UUID", ""))
    out_name = out_name or str(matched.get("Name", ""))
    teams = matched.get("TeamIdentifier") or []
    out_team = out_team or (str(teams[0]) if teams else "")

live_bundle_id = f"{bundle_id}.LiveActivity"
live_matched = None
if want_live_spec:
    for data in all_profiles:
        if str(data.get("UUID", "")) == want_live_spec or str(data.get("Name", "")) == want_live_spec:
            live_matched = data
            break
else:
    for data in all_profiles:
        ent = data.get("Entitlements") or {}
        app_id = str(ent.get("application-identifier") or "")
        teams = [str(t) for t in (data.get("TeamIdentifier") or [])]
        if out_team and teams and out_team not in teams:
            continue
        if app_id == f"{out_team}.{live_bundle_id}" or app_id.endswith(f".{live_bundle_id}"):
            live_matched = data
            break

out_live_spec = str(live_matched.get("Name", "")) if live_matched else want_live_spec
if not out_live_spec and live_matched:
    out_live_spec = str(live_matched.get("UUID", ""))

if matched or live_matched or out_live_spec:
    print(f"{out_uuid}\t{out_name}\t{out_team}\t{out_live_spec}")
PY
)"
  if [[ -n "$RESOLVED_PROFILE_META" ]]; then
    IFS=$'\t' read -r _res_uuid _res_name _res_team _res_live_spec <<<"$RESOLVED_PROFILE_META"
    [[ -z "$PROVISIONING_PROFILE_UUID" && -n "$_res_uuid" ]] && PROVISIONING_PROFILE_UUID="$_res_uuid"
    [[ -z "$PROVISIONING_PROFILE_NAME" && -n "$_res_name" ]] && PROVISIONING_PROFILE_NAME="$_res_name"
    [[ -z "$TEAM_ID" && -n "$_res_team" ]] && TEAM_ID="$_res_team"
    [[ -n "$_res_live_spec" ]] && LIVE_ACTIVITY_PROFILE_SPECIFIER="$_res_live_spec"
  fi
fi

if [[ "$UNSIGNED" -eq 0 && -z "$TEAM_ID" ]]; then
  echo "error: pass either --unsigned or --team-id <APPLE_TEAM_ID>" >&2
  usage >&2
  exit 1
fi

if [[ -z "$OUTPUT_DIR" ]]; then
  OUTPUT_DIR="$CACHE_DIR/out"
fi

mkdir -p "$CACHE_DIR" "$OUTPUT_DIR"

require_tool() {
  if ! command -v "$1" >/dev/null 2>&1; then
    echo "error: required tool '$1' not found on PATH" >&2
    exit 1
  fi
}

require_tool curl
require_tool shasum
require_tool cmake
require_tool xcodegen
require_tool xcodebuild
require_tool xcrun
require_tool vtool
require_tool otool
require_tool sips
require_tool plutil

echo "==> Active Xcode & iOS SDK:"
xcodebuild -version
echo "iphoneos SDK: $(xcrun --sdk iphoneos --show-sdk-version)"

# 1. Download and verify valhalla-wrapper.xcframework (ios-arm64 device slice) and tzdata.tar
VALHALLA_SLICE="$CACHE_DIR/valhalla-wrapper.xcframework/ios-arm64"
if [[ ! -f "$VALHALLA_SLICE/libvalhalla_all.a" ]]; then
  echo "==> Downloading valhalla-wrapper.xcframework (${VALHALLA_VERSION})..."
  curl -fsSL --retry 3 "$VALHALLA_ZIP_URL" -o "$CACHE_DIR/valhalla.zip"
  (
    cd "$CACHE_DIR"
    echo "${VALHALLA_ZIP_SHA256}  valhalla.zip" | shasum -a 256 -c -
    rm -rf valhalla-wrapper.xcframework
    ditto -x -k valhalla.zip .
  )
fi
test -f "$VALHALLA_SLICE/libvalhalla_all.a"

TZDATA_CACHE="$CACHE_DIR/tzdata.tar"
if [[ ! -f "$TZDATA_CACHE" ]]; then
  echo "==> Downloading tzdata.tar (${VALHALLA_VERSION})..."
  curl -fsSL --retry 3 "$TZDATA_URL" -o "$TZDATA_CACHE"
fi
(cd "$CACHE_DIR" && echo "${TZDATA_SHA256}  tzdata.tar" | shasum -a 256 -c -)

# 2. Locate Boost headers (needed by Valhalla C++ headers)
find_boost_headers() {
  if [[ -n "${BOOST_HEADERS:-}" && -f "${BOOST_HEADERS}/boost/version.hpp" ]]; then
    echo "$BOOST_HEADERS"
    return 0
  fi
  if command -v brew >/dev/null 2>&1; then
    local brew_inc
    brew_inc="$(brew --prefix boost 2>/dev/null)/include"
    if [[ -f "$brew_inc/boost/version.hpp" ]]; then
      echo "$brew_inc"
      return 0
    fi
  fi
  for candidate in "$HOME"/.cache/traverse/android-valhalla-sdk/*/include; do
    if [[ -f "$candidate/boost/version.hpp" ]]; then
      echo "$candidate"
      return 0
    fi
  done
  return 1
}

BOOST_INC="$(find_boost_headers || true)"
if [[ -z "$BOOST_INC" ]]; then
  echo "error: Boost headers not found. Install via 'brew install boost' or set BOOST_HEADERS." >&2
  exit 1
fi
echo "==> Using Boost headers: $BOOST_INC"

# 3. Compile libtraverse_native_core.dylib for iphoneos arm64
CMAKE_BUILD_TYPE="Release"
XCODE_CONFIG="Release"
KMP_TASK="linkReleaseFrameworkIosArm64"
KMP_VARIANT="releaseFramework"
if [[ "$DEBUG_BUILD" -eq 1 ]]; then
  CMAKE_BUILD_TYPE="Debug"
  XCODE_CONFIG="Debug"
  KMP_TASK="linkDebugFrameworkIosArm64"
  KMP_VARIANT="debugFramework"
fi

NATIVE_BUILD_DIR="$CACHE_DIR/native-iphoneos-arm64-${CMAKE_BUILD_TYPE}"
if [[ -f "$NATIVE_BUILD_DIR/CMakeCache.txt" ]] && ! grep -qF "CMAKE_HOME_DIRECTORY:INTERNAL=${NATIVE_WRAPPER_DIR}" "$NATIVE_BUILD_DIR/CMakeCache.txt"; then
  rm -rf "$NATIVE_BUILD_DIR"
fi
echo "==> Building libtraverse_native_core.dylib (iphoneos arm64, ${CMAKE_BUILD_TYPE})..."
cmake -S "$NATIVE_WRAPPER_DIR" -B "$NATIVE_BUILD_DIR" \
  -DCMAKE_SYSTEM_NAME=iOS \
  -DCMAKE_OSX_SYSROOT=iphoneos \
  -DCMAKE_OSX_ARCHITECTURES=arm64 \
  -DCMAKE_OSX_DEPLOYMENT_TARGET=16.4 \
  -DCMAKE_BUILD_TYPE="$CMAKE_BUILD_TYPE" \
  -DBOOST_HEADERS="$BOOST_INC" \
  -DVALHALLA_SLICE="$VALHALLA_SLICE"
cmake --build "$NATIVE_BUILD_DIR" --target traverse_native_core -j"$(sysctl -n hw.ncpu)"

NATIVE_DYLIB="$NATIVE_BUILD_DIR/traverse/apps/native-core/libtraverse_native_core.dylib"
test -f "$NATIVE_DYLIB"

VTOOL_NATIVE="$(vtool -show-build "$NATIVE_DYLIB")"
if ! grep -q "platform IOS$" <<<"$VTOOL_NATIVE" || grep -q "IOSSIMULATOR" <<<"$VTOOL_NATIVE"; then
  echo "error: libtraverse_native_core.dylib is NOT built for platform IOS!" >&2
  echo "$VTOOL_NATIVE" >&2
  exit 1
fi
echo "==> Verified libtraverse_native_core.dylib platform = IOS (arm64)"

# 4. Build KMP TraVerseStorage.framework for iosArm64
is_working_java() {
  local jhome="$1"
  [[ -n "$jhome" && -x "$jhome/bin/java" ]] && "$jhome/bin/java" -version >/dev/null 2>&1
}

find_or_bootstrap_java_home() {
  if is_working_java "${JAVA_HOME:-}"; then
    echo "$JAVA_HOME"
    return 0
  fi
  local sys_jdk
  sys_jdk="$(/usr/libexec/java_home -v 21 2>/dev/null || true)"
  if is_working_java "$sys_jdk"; then
    echo "$sys_jdk"
    return 0
  fi
  for candidate in \
    "/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home" \
    "$CACHE_DIR/jdk-21/Contents/Home"; do
    if is_working_java "$candidate"; then
      echo "$candidate"
      return 0
    fi
  done
  if [[ "$(uname -m)" == "arm64" ]]; then
    echo "==> Bootstrapping Temurin JDK 21 (macOS arm64) into $CACHE_DIR/jdk-21..." >&2
    curl -fsSL --retry 3 "$TEMURIN_JDK21_ARM64_URL" -o "$CACHE_DIR/jdk21.tar.gz"
    (cd "$CACHE_DIR" && echo "${TEMURIN_JDK21_ARM64_SHA256}  jdk21.tar.gz" | shasum -a 256 -c - >&2)
    rm -rf "$CACHE_DIR/jdk-21" "$CACHE_DIR/jdk-21-extract"
    mkdir -p "$CACHE_DIR/jdk-21-extract"
    tar -xzf "$CACHE_DIR/jdk21.tar.gz" -C "$CACHE_DIR/jdk-21-extract"
    local extracted
    extracted="$(find "$CACHE_DIR/jdk-21-extract" -mindepth 1 -maxdepth 1 -type d | head -1)"
    mv "$extracted" "$CACHE_DIR/jdk-21"
    rm -rf "$CACHE_DIR/jdk-21-extract" "$CACHE_DIR/jdk21.tar.gz"
    if is_working_java "$CACHE_DIR/jdk-21/Contents/Home"; then
      echo "$CACHE_DIR/jdk-21/Contents/Home"
      return 0
    fi
  fi
  return 1
}

find_or_bootstrap_gradle() {
  if [[ -n "${GRADLE:-}" && -x "$GRADLE" ]]; then
    echo "$GRADLE"
    return 0
  fi
  if [[ -x "$REPO_ROOT/gradlew" ]]; then
    echo "$REPO_ROOT/gradlew"
    return 0
  fi
  if command -v gradle >/dev/null 2>&1; then
    command -v gradle
    return 0
  fi
  local cached_gradle="$CACHE_DIR/gradle-${GRADLE_VERSION}/bin/gradle"
  if [[ -x "$cached_gradle" ]]; then
    echo "$cached_gradle"
    return 0
  fi
  echo "==> Bootstrapping Gradle ${GRADLE_VERSION} into $CACHE_DIR/gradle-${GRADLE_VERSION}..." >&2
  curl -fsSL --retry 3 "$GRADLE_ZIP_URL" -o "$CACHE_DIR/gradle.zip"
  (
    cd "$CACHE_DIR"
    echo "${GRADLE_ZIP_SHA256}  gradle.zip" | shasum -a 256 -c - >&2
    rm -rf "gradle-${GRADLE_VERSION}"
    ditto -x -k gradle.zip .
    rm -f gradle.zip
  )
  if [[ -x "$cached_gradle" ]]; then
    echo "$cached_gradle"
    return 0
  fi
  return 1
}

RESOLVED_JAVA_HOME="$(find_or_bootstrap_java_home || true)"
if [[ -z "$RESOLVED_JAVA_HOME" ]]; then
  echo "error: JDK 21 not found. Set JAVA_HOME or install OpenJDK 21." >&2
  exit 1
fi
RESOLVED_GRADLE="$(find_or_bootstrap_gradle || true)"
if [[ -z "$RESOLVED_GRADLE" ]]; then
  echo "error: Gradle not found. Set GRADLE or install Gradle ${GRADLE_VERSION}." >&2
  exit 1
fi
RESOLVED_ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"

echo "==> Building :packages:storage:${KMP_TASK}..."
(
  cd "$REPO_ROOT"
  JAVA_HOME="$RESOLVED_JAVA_HOME" \
  ANDROID_HOME="$RESOLVED_ANDROID_HOME" \
  "$RESOLVED_GRADLE" ":packages:storage:${KMP_TASK}" --no-configuration-cache
)

STORAGE_FW_DIR="$REPO_ROOT/packages/storage/build/bin/iosArm64/${KMP_VARIANT}"
test -d "$STORAGE_FW_DIR/TraVerseStorage.framework"

# 5. Stage tzdata.tar into TraVerseApp resources and generate Xcode project
mkdir -p "$APP_DIR/Resources"
cp "$TZDATA_CACHE" "$APP_DIR/Resources/tzdata.tar"

echo "==> Generating TraVerseApp.xcodeproj via XcodeGen..."
xcodegen generate --spec "$APP_DIR/project.yml"

# 6. Archive iphoneos arm64 app
ARCHIVE_PATH="$OUTPUT_DIR/TraVerseApp.xcarchive"
rm -rf "$ARCHIVE_PATH"

XCODEBUILD_ARGS=(
  -project "$APP_DIR/TraVerseApp.xcodeproj"
  -scheme TraVerseApp
  -configuration "$XCODE_CONFIG"
  -destination "generic/platform=iOS"
  -archivePath "$ARCHIVE_PATH"
  -derivedDataPath "$CACHE_DIR/DerivedData"
  # Pass target-scoped TRAVERSE_BUNDLE_ID (not global PRODUCT_BUNDLE_IDENTIFIER)
  # so SwiftPM resource bundles keep distinct CFBundleIdentifier values (prevents ITMS-90685).
  "TRAVERSE_BUNDLE_ID=$BUNDLE_ID"
  "MARKETING_VERSION=$MARKETING_VERSION"
  "CURRENT_PROJECT_VERSION=$BUILD_NUMBER"
  "TRAVERSE_IOS_NATIVE_CORE=$NATIVE_DYLIB"
  "TRAVERSE_IOS_STORAGE_FRAMEWORK_DIR=$STORAGE_FW_DIR"
  "TRAVERSE_REGION_PACK_CDN_URL=$CDN_URL"
  "TRAVERSE_REVENUECAT_IOS_KEY=$REVENUECAT_KEY"
  "TRAVERSE_SENTRY_EU_DSN=$SENTRY_DSN"
)

if [[ "$UNSIGNED" -eq 1 ]]; then
  echo "==> Archiving unsigned TraVerseApp.xcarchive (iphoneos arm64, v${MARKETING_VERSION} build ${BUILD_NUMBER})..."
  XCODEBUILD_ARGS+=(
    CODE_SIGNING_ALLOWED=NO
    CODE_SIGNING_REQUIRED=NO
    "TRAVERSE_CODE_SIGN_STYLE=Manual"
    "TRAVERSE_CODE_SIGN_IDENTITY="
    "TRAVERSE_PROVISIONING_PROFILE_SPECIFIER="
    "TRAVERSE_LIVE_ACTIVITY_PROFILE_SPECIFIER="
    "DEVELOPMENT_TEAM="
  )
elif [[ "$MANUAL_SIGNING" -eq 1 ]]; then
  PROFILE_SPECIFIER="${PROVISIONING_PROFILE_NAME:-$PROVISIONING_PROFILE_UUID}"
  echo "==> Archiving manual-signed TraVerseApp.xcarchive (team=${TEAM_ID}, bundle=${BUNDLE_ID}, v${MARKETING_VERSION} build ${BUILD_NUMBER}, profile=${PROFILE_SPECIFIER})..."
  # Pass target-scoped TRAVERSE_* signing vars (not global CODE_SIGN_STYLE/PROVISIONING_PROFILE_SPECIFIER)
  # so SwiftPM resource bundles (RevenueCat, ZIPFoundation, etc.) do not fail with unsupported provisioning profile.
  XCODEBUILD_ARGS+=(
    "DEVELOPMENT_TEAM=$TEAM_ID"
    "TRAVERSE_CODE_SIGN_STYLE=Manual"
    "TRAVERSE_CODE_SIGN_IDENTITY=$CODE_SIGN_IDENTITY"
    "TRAVERSE_PROVISIONING_PROFILE_SPECIFIER=$PROFILE_SPECIFIER"
    "TRAVERSE_LIVE_ACTIVITY_PROFILE_SPECIFIER=$LIVE_ACTIVITY_PROFILE_SPECIFIER"
  )
else
  echo "==> Archiving signed TraVerseApp.xcarchive (team=${TEAM_ID}, bundle=${BUNDLE_ID}, v${MARKETING_VERSION} build ${BUILD_NUMBER})..."
  XCODEBUILD_ARGS+=(
    "DEVELOPMENT_TEAM=$TEAM_ID"
    "TRAVERSE_CODE_SIGN_STYLE=Automatic"
    "TRAVERSE_PROVISIONING_PROFILE_SPECIFIER="
    "TRAVERSE_LIVE_ACTIVITY_PROFILE_SPECIFIER="
    -allowProvisioningUpdates
  )
fi

xcodebuild "${XCODEBUILD_ARGS[@]}" archive

# 7. Verify archive contents (including ITMS-90171 framework bundle structure gate)
APP_BUNDLE="$ARCHIVE_PATH/Products/Applications/TraVerseApp.app"
FW_BUNDLE="$APP_BUNDLE/Frameworks/TraVerseNativeCore.framework"
FW_BIN="$FW_BUNDLE/TraVerseNativeCore"
FW_PLIST="$FW_BUNDLE/Info.plist"
APPEX_BUNDLE="$APP_BUNDLE/PlugIns/TraVerseLiveActivityExtension.appex"
APPEX_BIN="$APPEX_BUNDLE/TraVerseLiveActivityExtension"
APPEX_PLIST="$APPEX_BUNDLE/Info.plist"
test -d "$APP_BUNDLE"
test -f "$APP_BUNDLE/TraVerseApp"
test -d "$FW_BUNDLE"
test -f "$FW_BIN"
test -f "$FW_PLIST"
test -d "$APPEX_BUNDLE"
test -f "$APPEX_BIN"
test -f "$APPEX_PLIST"
test -f "$APP_BUNDLE/tzdata.tar"
test -f "$APP_BUNDLE/PrivacyInfo.xcprivacy"
test -f "$APP_BUNDLE/Info.plist"

LOOSE_DYLIBS="$(find "$APP_BUNDLE/Frameworks" -maxdepth 1 -name '*.dylib')"
if [[ -n "$LOOSE_DYLIBS" ]]; then
  echo "error: ITMS-90171 violation — loose *.dylib found in TraVerseApp.app/Frameworks/: $LOOSE_DYLIBS" >&2
  exit 1
fi

FILE_APP="$(file "$APP_BUNDLE/TraVerseApp")"
if ! grep -q "arm64" <<<"$FILE_APP"; then
  echo "error: TraVerseApp binary is not arm64: $FILE_APP" >&2
  exit 1
fi

VTOOL_APP="$(vtool -show-build "$APP_BUNDLE/TraVerseApp")"
if ! grep -q "platform IOS$" <<<"$VTOOL_APP" || grep -q "IOSSIMULATOR" <<<"$VTOOL_APP"; then
  echo "error: TraVerseApp binary is not platform IOS!" >&2
  echo "$VTOOL_APP" >&2
  exit 1
fi

VTOOL_EMBEDDED="$(vtool -show-build "$FW_BIN")"
if ! grep -q "platform IOS$" <<<"$VTOOL_EMBEDDED" || grep -q "IOSSIMULATOR" <<<"$VTOOL_EMBEDDED"; then
  echo "error: Embedded TraVerseNativeCore.framework binary is not platform IOS!" >&2
  echo "$VTOOL_EMBEDDED" >&2
  exit 1
fi

FILE_APPEX="$(file "$APPEX_BIN")"
if ! grep -q "arm64" <<<"$FILE_APPEX"; then
  echo "error: TraVerseLiveActivityExtension binary is not arm64: $FILE_APPEX" >&2
  exit 1
fi

VTOOL_APPEX="$(vtool -show-build "$APPEX_BIN")"
if ! grep -q "platform IOS$" <<<"$VTOOL_APPEX" || grep -q "IOSSIMULATOR" <<<"$VTOOL_APPEX"; then
  echo "error: TraVerseLiveActivityExtension binary is not platform IOS!" >&2
  echo "$VTOOL_APPEX" >&2
  exit 1
fi

OTOOL_APPEX="$(otool -L "$APPEX_BIN")"
if grep -qE "MapLibre|TraVerseNativeCore|TraVerseStorage" <<<"$OTOOL_APPEX"; then
  echo "error: TraVerseLiveActivityExtension MUST NOT link heavy frameworks (MapLibre/TraVerseNativeCore/TraVerseStorage)!" >&2
  echo "$OTOOL_APPEX" >&2
  exit 1
fi

INSTALL_NAME="$(otool -D "$FW_BIN" | tail -n +2 | tr -d '[:space:]')"
if [[ "$INSTALL_NAME" != "@rpath/TraVerseNativeCore.framework/TraVerseNativeCore" ]]; then
  echo "error: Bad TraVerseNativeCore install_name: '$INSTALL_NAME'" >&2
  exit 1
fi

python3 - "$APP_BUNDLE" "$APP_BUNDLE/Info.plist" "$FW_PLIST" "$APPEX_PLIST" "$CDN_URL" "$BUNDLE_ID" "$MARKETING_VERSION" "$BUILD_NUMBER" <<'PY'
import os, plistlib, sys

app_bundle_dir, plist_path, fw_plist_path, appex_plist_path, expected_cdn, expected_bundle_id, expected_version, expected_build = sys.argv[1:9]
with open(plist_path, "rb") as f:
    info = plistlib.load(f)

assert info.get("CFBundleIdentifier") == expected_bundle_id, (
    f"Bad main app CFBundleIdentifier: {info.get('CFBundleIdentifier')} != {expected_bundle_id}"
)
assert info.get("NSSupportsLiveActivities") is True, f"Missing/false NSSupportsLiveActivities: {info.get('NSSupportsLiveActivities')}"
assert info.get("UIBackgroundModes") == ["location"], f"Bad UIBackgroundModes: {info.get('UIBackgroundModes')}"
assert info.get("ITSAppUsesNonExemptEncryption") is False, f"Bad ITSAppUsesNonExemptEncryption: {info.get('ITSAppUsesNonExemptEncryption')}"
assert info.get("TRAVERSE_REGION_PACK_CDN_URL") == expected_cdn, f"Bad CDN URL: {info.get('TRAVERSE_REGION_PACK_CDN_URL')}"
assert info.get("TraVersePrivacyPolicyURL") == "https://traverse-bike.pages.dev/privacy", f"Bad Privacy URL: {info.get('TraVersePrivacyPolicyURL')}"
assert info.get("TraVerseTermsOfUseURL") == "https://traverse-bike.pages.dev/terms", f"Bad Terms URL: {info.get('TraVerseTermsOfUseURL')}"
assert info.get("CFBundleShortVersionString") == expected_version, f"Bad version: {info.get('CFBundleShortVersionString')} != {expected_version}"
assert info.get("CFBundleVersion") == expected_build, f"Bad build number: {info.get('CFBundleVersion')} != {expected_build}"
assert info.get("NSLocationWhenInUseUsageDescription"), "Missing NSLocationWhenInUseUsageDescription"
assert info.get("NSLocationAlwaysAndWhenInUseUsageDescription"), "Missing NSLocationAlwaysAndWhenInUseUsageDescription"
assert info.get("NSHealthShareUsageDescription"), "Missing NSHealthShareUsageDescription"
assert info.get("NSHealthUpdateUsageDescription"), "Missing NSHealthUpdateUsageDescription"

with open(fw_plist_path, "rb") as f:
    fw_info = plistlib.load(f)

assert fw_info.get("CFBundleExecutable") == "TraVerseNativeCore", f"Bad FW executable: {fw_info.get('CFBundleExecutable')}"
assert fw_info.get("CFBundleIdentifier") == f"{expected_bundle_id}.TraVerseNativeCore", f"Bad FW bundle ID: {fw_info.get('CFBundleIdentifier')}"
assert fw_info.get("CFBundleName") == "TraVerseNativeCore", f"Bad FW name: {fw_info.get('CFBundleName')}"
assert fw_info.get("CFBundlePackageType") == "FMWK", f"Bad FW package type: {fw_info.get('CFBundlePackageType')}"
assert fw_info.get("CFBundleInfoDictionaryVersion") == "6.0", f"Bad FW info dict version: {fw_info.get('CFBundleInfoDictionaryVersion')}"
assert fw_info.get("CFBundleShortVersionString") == expected_version, f"Bad FW version: {fw_info.get('CFBundleShortVersionString')} != {expected_version}"
assert fw_info.get("CFBundleVersion") == expected_build, f"Bad FW build number: {fw_info.get('CFBundleVersion')} != {expected_build}"
assert fw_info.get("MinimumOSVersion") == "16.4", f"Bad FW MinimumOSVersion: {fw_info.get('MinimumOSVersion')}"
assert fw_info.get("CFBundleSupportedPlatforms") == ["iPhoneOS"], f"Bad FW platforms: {fw_info.get('CFBundleSupportedPlatforms')}"

with open(appex_plist_path, "rb") as f:
    appex_info = plistlib.load(f)

expected_appex_id = f"{expected_bundle_id}.LiveActivity"
assert appex_info.get("CFBundleIdentifier") == expected_appex_id, (
    f"Bad LiveActivity .appex CFBundleIdentifier: {appex_info.get('CFBundleIdentifier')} != {expected_appex_id}"
)
assert appex_info.get("CFBundleShortVersionString") == expected_version, (
    f"Bad LiveActivity .appex version: {appex_info.get('CFBundleShortVersionString')} != {expected_version}"
)
assert appex_info.get("CFBundleVersion") == expected_build, (
    f"Bad LiveActivity .appex build number: {appex_info.get('CFBundleVersion')} != {expected_build}"
)
ns_ext = appex_info.get("NSExtension") or {}
assert ns_ext.get("NSExtensionPointIdentifier") == "com.apple.widgetkit-extension", (
    f"Bad LiveActivity NSExtensionPointIdentifier: {ns_ext.get('NSExtensionPointIdentifier')}"
)

# ITMS-90685 gate: every nested .bundle / .framework / .appex must have a unique CFBundleIdentifier != main app bundle ID.
seen_bundle_ids = {expected_bundle_id: "Info.plist"}
nested_bundles = []
for root, _dirs, files in os.walk(app_bundle_dir):
    if "Info.plist" not in files:
        continue
    full_plist = os.path.join(root, "Info.plist")
    rel_plist = os.path.relpath(full_plist, app_bundle_dir)
    if rel_plist == "Info.plist":
        continue
    parent_name = os.path.basename(root)
    if not (parent_name.endswith(".bundle") or parent_name.endswith(".framework") or parent_name.endswith(".appex")):
        continue
    with open(full_plist, "rb") as f:
        nested_info = plistlib.load(f)
    bid = str(nested_info.get("CFBundleIdentifier") or "").strip()
    assert bid, f"ITMS-90685 violation: missing CFBundleIdentifier in {rel_plist}"
    assert bid != expected_bundle_id, (
        f"ITMS-90685 violation: nested bundle {rel_plist} collides with main app CFBundleIdentifier '{expected_bundle_id}'"
    )
    assert bid not in seen_bundle_ids, (
        f"ITMS-90685 violation: duplicate CFBundleIdentifier '{bid}' in {rel_plist} and {seen_bundle_ids[bid]}"
    )
    seen_bundle_ids[bid] = rel_plist
    nested_bundles.append((rel_plist, bid))

print(
    f"Verified Info.plist + TraVerseNativeCore.framework + TraVerseLiveActivityExtension.appex + {len(nested_bundles)} nested bundle(s) "
    f"(v{expected_version} build {expected_build}, ITMS-90171 & ITMS-90685 clean, 0 loose *.dylib, otool -D & vtool IOS OK)"
)
for rel_plist, bid in sorted(nested_bundles):
    print(f"  - {rel_plist}: {bid}")
PY

ICON_PATH="$APP_DIR/Assets.xcassets/AppIcon.appiconset/AppIcon-1024.png"
SIPS_OUT="$(sips -g pixelWidth -g pixelHeight -g hasAlpha "$ICON_PATH")"
if ! grep -q "pixelWidth: 1024" <<<"$SIPS_OUT" || ! grep -q "pixelHeight: 1024" <<<"$SIPS_OUT" || ! grep -q "hasAlpha: no" <<<"$SIPS_OUT"; then
  echo "error: AppIcon-1024.png failed 1024x1024 no-alpha check!" >&2
  echo "$SIPS_OUT" >&2
  exit 1
fi

echo "==> Archive verified successfully: $ARCHIVE_PATH"

# 8. Export TestFlight IPA when signed with --team-id
if [[ "$UNSIGNED" -eq 0 ]]; then
  EXPORT_DIR="$OUTPUT_DIR/export"
  EXPORT_PLIST="$OUTPUT_DIR/ExportOptions.plist"
  rm -rf "$EXPORT_DIR"
  EXPORT_ARGS=(
    -exportArchive
    -archivePath "$ARCHIVE_PATH"
    -exportPath "$EXPORT_DIR"
    -exportOptionsPlist "$EXPORT_PLIST"
  )
  if [[ "$MANUAL_SIGNING" -eq 1 ]]; then
    PROFILE_SPECIFIER="${PROVISIONING_PROFILE_NAME:-$PROVISIONING_PROFILE_UUID}"
    python3 - "$EXPORT_PLIST" "$TEAM_ID" "$CODE_SIGN_IDENTITY" "$BUNDLE_ID" "$PROFILE_SPECIFIER" "$LIVE_ACTIVITY_PROFILE_SPECIFIER" <<'PY'
import plistlib, sys

out_path, team_id, cert, bundle_id, profile, live_activity_profile = sys.argv[1:7]
profiles = {bundle_id: profile}
if live_activity_profile:
    profiles[f"{bundle_id}.LiveActivity"] = live_activity_profile
payload = {
    "destination": "export",
    "manageAppVersionAndBuildNumber": False,
    "method": "app-store-connect",
    "provisioningProfiles": profiles,
    "signingCertificate": cert,
    "signingStyle": "manual",
    "stripSwiftSymbols": True,
    "teamID": team_id,
    "uploadSymbols": True,
}
with open(out_path, "wb") as f:
    plistlib.dump(payload, f, fmt=plistlib.FMT_XML)
PY
  else
    python3 - "$EXPORT_PLIST" "$TEAM_ID" <<'PY'
import plistlib, sys

out_path, team_id = sys.argv[1:3]
payload = {
    "destination": "export",
    "manageAppVersionAndBuildNumber": False,
    "method": "app-store-connect",
    "signingStyle": "automatic",
    "stripSwiftSymbols": True,
    "teamID": team_id,
    "uploadSymbols": True,
}
with open(out_path, "wb") as f:
    plistlib.dump(payload, f, fmt=plistlib.FMT_XML)
PY
    EXPORT_ARGS+=(-allowProvisioningUpdates)
  fi
  echo "==> Exporting TestFlight .ipa..."
  xcodebuild "${EXPORT_ARGS[@]}"

  IPA_PATH="$EXPORT_DIR/TraVerseApp.ipa"
  test -f "$IPA_PATH"
  echo "==> Exported TestFlight IPA: $IPA_PATH"
  echo ""
  echo "Upload to TestFlight Internal with either:"
  echo "  xcrun altool --upload-app -f \"$IPA_PATH\" -t ios --apiKey <KEY_ID> --apiIssuer <ISSUER_ID>"
  echo "  # or with asc CLI / Transporter.app"
fi
