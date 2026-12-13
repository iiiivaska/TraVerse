#!/usr/bin/env bash
set -euo pipefail

REPO_ROOT="$(git rev-parse --show-toplevel 2>/dev/null || pwd)"
MODE="apk"
ENSURE_LOCAL_KEYSTORE=0
SKIP_COMPLIANCE=0
SELF_TEST=0

usage() {
  cat <<'EOF'
Usage: ./scripts/build-android-release.sh [options]

Builds TraVerse Android release APK and/or AAB, runs Gate 3 APK audit
(16 KB PT_LOAD, zipalign -c -P 16, symbol hygiene, <= 55 MiB), and
runs Google Play store compliance checks.

Options:
  --apk                    Build release APK only (default)
  --aab                    Build release AAB only
  --both                   Build both release APK and AAB
  --ensure-local-keystore  Create/reuse a persistent local release keystore outside the repo
                           (${TRAVERSE_SIGNING_DIR:-$HOME/.traverse-signing}/traverse-local-release.jks)
                           when external TRAVERSE_ANDROID_KEYSTORE_* env vars are not set
  --skip-compliance        Skip ./scripts/check-store-compliance.sh --bootstrap --platform android
  --self-test              Run built-in helper unit checks (tilde expansion & APK resolution)
  -h, --help               Show this help
EOF
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --apk)
      MODE="apk"
      shift
      ;;
    --aab)
      MODE="aab"
      shift
      ;;
    --both)
      MODE="both"
      shift
      ;;
    --ensure-local-keystore)
      ENSURE_LOCAL_KEYSTORE=1
      shift
      ;;
    --skip-compliance)
      SKIP_COMPLIANCE=1
      shift
      ;;
    --self-test)
      SELF_TEST=1
      shift
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      echo "Unknown argument: $1" >&2
      usage >&2
      exit 1
      ;;
  esac
done

expand_leading_tilde() {
  local raw="$1"
  if [[ "$raw" == "~" ]]; then
    printf '%s\n' "$HOME"
  elif [[ "$raw" == "~/"* ]]; then
    printf '%s\n' "$HOME/${raw:2}"
  else
    printf '%s\n' "$raw"
  fi
}

resolve_release_apk() {
  local apk_dir="$1"
  local meta_file="$apk_dir/output-metadata.json"
  if [[ -f "$meta_file" ]]; then
    local meta_out=""
    meta_out="$(python3 -c '
import json, sys
try:
    data = json.load(open(sys.argv[1], encoding="utf-8"))
    elems = data.get("elements") or []
    if elems and isinstance(elems[0].get("outputFile"), str):
        print(elems[0]["outputFile"])
except Exception:
    pass
' "$meta_file" 2>/dev/null || true)"
    if [[ -n "$meta_out" && -f "$apk_dir/$meta_out" ]]; then
      printf '%s\n' "$apk_dir/$meta_out"
      return 0
    fi
  fi
  if [[ -f "$apk_dir/android-release.apk" ]]; then
    printf '%s\n' "$apk_dir/android-release.apk"
    return 0
  fi
  if [[ -f "$apk_dir/android-release-unsigned.apk" ]]; then
    printf '%s\n' "$apk_dir/android-release-unsigned.apk"
    return 0
  fi
  return 1
}

if [[ "$SELF_TEST" -eq 1 ]]; then
  [[ "$(expand_leading_tilde "~/keys/test.jks")" == "$HOME/keys/test.jks" ]] || { echo "FAIL: ~/keys/test.jks" >&2; exit 1; }
  [[ "$(expand_leading_tilde "~")" == "$HOME" ]] || { echo "FAIL: ~" >&2; exit 1; }
  [[ "$(expand_leading_tilde "/abs/keys/test.jks")" == "/abs/keys/test.jks" ]] || { echo "FAIL: /abs/keys/test.jks" >&2; exit 1; }
  TMP_APK_DIR="$(mktemp -d)"
  trap 'rm -rf "$TMP_APK_DIR"' EXIT
  : > "$TMP_APK_DIR/android-release.apk"
  : > "$TMP_APK_DIR/android-release-unsigned.apk"
  [[ "$(resolve_release_apk "$TMP_APK_DIR")" == "$TMP_APK_DIR/android-release.apk" ]] || { echo "FAIL: signed fallback" >&2; exit 1; }
  printf '{"elements":[{"outputFile":"android-release-unsigned.apk"}]}\n' > "$TMP_APK_DIR/output-metadata.json"
  [[ "$(resolve_release_apk "$TMP_APK_DIR")" == "$TMP_APK_DIR/android-release-unsigned.apk" ]] || { echo "FAIL: metadata unsigned" >&2; exit 1; }
  printf '{"elements":[{"outputFile":"android-release.apk"}]}\n' > "$TMP_APK_DIR/output-metadata.json"
  [[ "$(resolve_release_apk "$TMP_APK_DIR")" == "$TMP_APK_DIR/android-release.apk" ]] || { echo "FAIL: metadata signed" >&2; exit 1; }
  echo "build-android-release self-test: PASS (6 cases)"
  exit 0
fi

detect_android_home() {
  local candidates=(
    "${ANDROID_HOME:-}"
    "${ANDROID_SDK_ROOT:-}"
    "$HOME/Library/Android/sdk"
    "$HOME/Android/Sdk"
    "/usr/local/lib/android/sdk"
  )
  local dir
  for dir in "${candidates[@]}"; do
    if [[ -n "$dir" && -d "$dir" ]]; then
      printf '%s\n' "$dir"
      return 0
    fi
  done
  return 1
}

detect_java_home() {
  if [[ -n "${JAVA_HOME:-}" && -x "${JAVA_HOME}/bin/java" ]]; then
    printf '%s\n' "$JAVA_HOME"
    return 0
  fi
  if [[ -x "/usr/libexec/java_home" ]]; then
    local mac_jdk=""
    mac_jdk="$(/usr/libexec/java_home -v 21 2>/dev/null || /usr/libexec/java_home -v 17+ 2>/dev/null || true)"
    if [[ -n "$mac_jdk" && -x "$mac_jdk/bin/java" ]]; then
      printf '%s\n' "$mac_jdk"
      return 0
    fi
  fi
  local candidates=(
    "$HOME/.cache/traverse/tooling/jdk-21/Contents/Home"
    "/tmp/trv-tooling/jdk-21/Contents/Home"
    "/tmp/jdk21/Contents/Home"
    "/Applications/Android Studio.app/Contents/jbr/Contents/Home"
  )
  local dir
  for dir in "${candidates[@]}"; do
    if [[ -x "$dir/bin/java" ]]; then
      printf '%s\n' "$dir"
      return 0
    fi
  done
  return 1
}

detect_gradle() {
  if [[ -n "${GRADLE_BIN:-}" && -x "${GRADLE_BIN}" ]]; then
    printf '%s\n' "$GRADLE_BIN"
    return 0
  fi
  if [[ -x "$REPO_ROOT/gradlew" ]]; then
    printf '%s\n' "$REPO_ROOT/gradlew"
    return 0
  fi
  if command -v gradle >/dev/null 2>&1; then
    command -v gradle
    return 0
  fi
  local candidates=(
    "$HOME/.cache/traverse/tooling/gradle-8.13/bin/gradle"
    "/opt/homebrew/bin/gradle"
    "/usr/local/bin/gradle"
    "/tmp/trv-tooling/gradle-8.13/bin/gradle"
    "/tmp/gradle-8.13/bin/gradle"
  )
  local bin
  for bin in "${candidates[@]}"; do
    if [[ -x "$bin" ]]; then
      printf '%s\n' "$bin"
      return 0
    fi
  done
  return 1
}

ANDROID_HOME="$(detect_android_home || true)"
if [[ -z "$ANDROID_HOME" ]]; then
  echo "ERROR: Android SDK not found. Set ANDROID_HOME (e.g. ~/Library/Android/sdk)." >&2
  exit 1
fi
export ANDROID_HOME
export ANDROID_SDK_ROOT="$ANDROID_HOME"

if ! command -v zipalign >/dev/null 2>&1 && [[ -d "$ANDROID_HOME/build-tools" ]]; then
  LATEST_BT="$(ls -1 "$ANDROID_HOME/build-tools" | sort -V | tail -n 1 || true)"
  if [[ -n "$LATEST_BT" && -x "$ANDROID_HOME/build-tools/$LATEST_BT/zipalign" ]]; then
    export PATH="$ANDROID_HOME/build-tools/$LATEST_BT:$PATH"
  fi
fi

JAVA_HOME_DETECTED="$(detect_java_home || true)"
if [[ -n "$JAVA_HOME_DETECTED" ]]; then
  export JAVA_HOME="$JAVA_HOME_DETECTED"
  export PATH="$JAVA_HOME/bin:$PATH"
fi

GRADLE_CMD="$(detect_gradle || true)"
if [[ -z "$GRADLE_CMD" ]]; then
  echo "ERROR: Neither ./gradlew nor gradle was found. Install Gradle 8.13 or set GRADLE_BIN." >&2
  exit 1
fi

has_external_signing() {
  local ks_path="${TRAVERSE_ANDROID_KEYSTORE_PATH:-}"
  if [[ -n "$ks_path" ]]; then
    ks_path="$(expand_leading_tilde "$ks_path")"
    export TRAVERSE_ANDROID_KEYSTORE_PATH="$ks_path"
  fi
  [[ -n "$ks_path" ]] &&
  [[ -f "$ks_path" ]] &&
  [[ -n "${TRAVERSE_ANDROID_KEYSTORE_PASSWORD:-}" ]] &&
  [[ -n "${TRAVERSE_ANDROID_KEY_ALIAS:-}" ]] &&
  [[ -n "${TRAVERSE_ANDROID_KEY_PASSWORD:-}" ]]
}

ensure_local_keystore() {
  local signing_dir
  signing_dir="$(expand_leading_tilde "${TRAVERSE_SIGNING_DIR:-$HOME/.traverse-signing}")"
  mkdir -p "$signing_dir"
  chmod 700 "$signing_dir"

  # INVARIANT: local signing keystores must live strictly outside the git repository (SECURITY.md).
  local abs_repo abs_signing
  abs_repo="$(cd "$REPO_ROOT" && pwd -P)"
  abs_signing="$(cd "$signing_dir" && pwd -P)"
  if [[ "$abs_signing" == "$abs_repo" || "$abs_signing" == "$abs_repo/"* ]]; then
    echo "ERROR: TRAVERSE_SIGNING_DIR ('$abs_signing') must be outside the git repository ('$abs_repo')." >&2
    exit 1
  fi

  local keystore_file="$abs_signing/traverse-local-release.jks"
  local env_file="$abs_signing/traverse-local-release.env"
  local alias_name="traverse-local-release"

  if [[ -f "$keystore_file" && -f "$env_file" ]]; then
    chmod 600 "$keystore_file" "$env_file"
    # shellcheck disable=SC1090
    source "$env_file"
  elif [[ -f "$keystore_file" ]]; then
    echo "ERROR: Keystore exists at '$keystore_file' without companion '$env_file'." >&2
    echo "Set TRAVERSE_ANDROID_KEYSTORE_* env vars explicitly or remove the orphaned keystore." >&2
    exit 1
  else
    local keytool_bin=""
    if [[ -n "${JAVA_HOME:-}" && -x "${JAVA_HOME}/bin/keytool" ]]; then
      keytool_bin="${JAVA_HOME}/bin/keytool"
    elif command -v keytool >/dev/null 2>&1; then
      keytool_bin="$(command -v keytool)"
    else
      echo "ERROR: keytool not found; install JDK 21 or set JAVA_HOME." >&2
      exit 1
    fi

    local generated_pass=""
    generated_pass="$(python3 -c 'import secrets, string; alphabet = string.ascii_letters + string.digits; print("".join(secrets.choice(alphabet) for _ in range(32)))')"
    TRAVERSE_LOCAL_KEYTOOL_PASS="$generated_pass" \
      "$keytool_bin" -genkeypair -noprompt \
        -keystore "$keystore_file" \
        -storetype PKCS12 \
        -keyalg RSA \
        -keysize 2048 \
        -validity 10000 \
        -alias "$alias_name" \
        -storepass:env TRAVERSE_LOCAL_KEYTOOL_PASS \
        -keypass:env TRAVERSE_LOCAL_KEYTOOL_PASS \
        -dname "CN=TraVerse Local Release, OU=Mobile, O=TraVerse, L=Local, C=XX" >/dev/null
    chmod 600 "$keystore_file"

    (
      umask 077
      cat > "$env_file" <<EOF
TRAVERSE_ANDROID_KEYSTORE_PATH="$keystore_file"
TRAVERSE_ANDROID_KEYSTORE_PASSWORD="$generated_pass"
TRAVERSE_ANDROID_KEY_ALIAS="$alias_name"
TRAVERSE_ANDROID_KEY_PASSWORD="$generated_pass"
EOF
    )
    chmod 600 "$env_file"
    # shellcheck disable=SC1090
    source "$env_file"
    echo "Created persistent local release keystore: $keystore_file (mode 600)"
  fi

  export TRAVERSE_ANDROID_KEYSTORE_PATH
  export TRAVERSE_ANDROID_KEYSTORE_PASSWORD
  export TRAVERSE_ANDROID_KEY_ALIAS
  export TRAVERSE_ANDROID_KEY_PASSWORD
}

if ! has_external_signing && [[ "$ENSURE_LOCAL_KEYSTORE" -eq 1 ]]; then
  ensure_local_keystore
fi

SIGNING_MODE="unsigned"
if has_external_signing; then
  SIGNING_MODE="signed"
fi

GRADLE_TASKS=()
case "$MODE" in
  apk)
    GRADLE_TASKS+=(":apps:android:assembleRelease")
    ;;
  aab)
    GRADLE_TASKS+=(":apps:android:bundleRelease")
    ;;
  both)
    GRADLE_TASKS+=(":apps:android:assembleRelease" ":apps:android:bundleRelease")
    ;;
esac

echo "=== Building Android Release (mode=$MODE, signing=$SIGNING_MODE) ==="
echo "ANDROID_HOME=$ANDROID_HOME"
echo "GRADLE=$GRADLE_CMD"

(
  cd "$REPO_ROOT"
  "$GRADLE_CMD" "${GRADLE_TASKS[@]}" --no-daemon --no-configuration-cache
)

format_mib() {
  python3 -c 'import os, sys; print(f"{os.path.getsize(sys.argv[1]) / (1024 * 1024):.2f}")' "$1"
}

APK_OUT=""
AAB_OUT=""

if [[ "$MODE" == "apk" || "$MODE" == "both" ]]; then
  APK_OUT="$(resolve_release_apk "$REPO_ROOT/apps/android/build/outputs/apk/release" || true)"
  if [[ -z "$APK_OUT" || ! -f "$APK_OUT" ]]; then
    echo "ERROR: Expected release APK not found in $REPO_ROOT/apps/android/build/outputs/apk/release" >&2
    exit 1
  fi
  if [[ "$(basename "$APK_OUT")" == "android-release.apk" ]]; then
    SIGNING_MODE="signed"
  elif [[ "$(basename "$APK_OUT")" == "android-release-unsigned.apk" ]]; then
    SIGNING_MODE="unsigned"
  fi
  echo "=== Gate 3 APK Audit ==="
  python3 "$REPO_ROOT/scripts/check-apk-gate3.py" "$APK_OUT" --require-zipalign --max-size-mb 55
fi

if [[ "$MODE" == "aab" || "$MODE" == "both" ]]; then
  AAB_OUT="$REPO_ROOT/apps/android/build/outputs/bundle/release/android-release.aab"
  if [[ ! -f "$AAB_OUT" ]]; then
    echo "ERROR: Expected release AAB not found at $AAB_OUT" >&2
    exit 1
  fi
fi

if [[ "$SKIP_COMPLIANCE" -eq 0 ]]; then
  echo "=== Google Play Store Compliance Check ==="
  "$REPO_ROOT/scripts/check-store-compliance.sh" --bootstrap --platform android
fi

echo ""
echo "=== Android Release Build Summary ==="
if [[ -n "$APK_OUT" ]]; then
  echo "APK ($SIGNING_MODE): $APK_OUT ($(format_mib "$APK_OUT") MiB)"
fi
if [[ -n "$AAB_OUT" ]]; then
  echo "AAB ($SIGNING_MODE): $AAB_OUT ($(format_mib "$AAB_OUT") MiB)"
fi
