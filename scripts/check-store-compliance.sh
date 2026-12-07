#!/usr/bin/env bash
# Pre-submission Apple App Store & Google Play compliance wrapper for TraVerse.
# Runs mjmirza/app-store-compliance (`agent-os/hooks/app-store-compliance-guard.sh`)
# cleanly from an external local clone without vendoring third-party ORA-2.3 files
# into the TraVerse repository or Layer-0 SDKs.
#
# Exit codes:
#   0 -> CLEAR (0 critical rejection risks, or APP_STORE_GUARD_OK=1 override)
#   2 -> BLOCKED (1+ [CRITICAL] App Store / Google Play rejection risk found)
#   1 -> NOT CHECKED (playbook not cloned yet, missing native project, or scan error)

set -euo pipefail

REPO_ROOT=$(git rev-parse --show-toplevel 2>/dev/null || pwd)
PLAYBOOK_URL="https://github.com/mjmirza/app-store-compliance.git"
# Pinned verified commit (v2.5.7, 2026-12-07) for reproducible supply-chain safety
PINNED_SHA="ad37ccff08d6aeb3d0eb7eeb8ab4e8145412eade"
PLAYBOOK_DIR="${APP_STORE_COMPLIANCE_DIR:-$HOME/repositories/app-store-compliance}"

PLATFORM="ios"
CUSTOM_PATH=""
BOOTSTRAP=0
UPDATE=0
ALLOW_UNCHECKED=0
SELF_TEST=0

usage() {
  cat <<'EOF'
Usage: ./scripts/check-store-compliance.sh [options]

Options:
  --platform ios|android|both   Target platform directory (default: ios -> apps/ios)
  --path <dir>                  Explicit directory to scan (overrides --platform)
  --bootstrap                   Clone pinned mjmirza/app-store-compliance if absent
  --update                      Pull latest upstream rules into local playbook clone
  --allow-unchecked             Exit 0 (instead of 1) when native project is not created yet;
                                still exits 2 on any [CRITICAL] rejection risk
  --self-test                   Run built-in wrapper self-test
  -h, --help                    Show this help
EOF
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --platform)
      if [[ $# -lt 2 || -z "${2:-}" ]]; then
        echo "Missing value for --platform" >&2
        usage >&2
        exit 1
      fi
      PLATFORM="$2"
      shift 2
      ;;
    --path)
      if [[ $# -lt 2 || -z "${2:-}" ]]; then
        echo "Missing value for --path" >&2
        usage >&2
        exit 1
      fi
      CUSTOM_PATH="$2"
      shift 2
      ;;
    --bootstrap)
      BOOTSTRAP=1
      shift
      ;;
    --update)
      UPDATE=1
      shift
      ;;
    --allow-unchecked)
      ALLOW_UNCHECKED=1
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

if [[ "$SELF_TEST" -eq 1 ]]; then
  TMP_DIR=$(mktemp -d)
  trap 'rm -rf "$TMP_DIR"' EXIT
  mkdir -p "$TMP_DIR/playbook/agent-os/hooks" "$TMP_DIR/target"
  cat > "$TMP_DIR/playbook/agent-os/hooks/app-store-compliance-guard.sh" <<'MOCK'
#!/usr/bin/env bash
case "${MOCK_MODE:-clear}" in
  clear) echo "CLEAR. 0 critical risks"; exit 0 ;;
  blocked) echo "BLOCKED. 1 critical rejection risk"; exit 2 ;;
  unchecked) echo "NOT CHECKED. No iOS or Android project was found in $1"; exit 1 ;;
  error) echo "NOT CHECKED. The scan could not run because buffer write failed."; exit 1 ;;
esac
MOCK
  chmod +x "$TMP_DIR/playbook/agent-os/hooks/app-store-compliance-guard.sh"

  APP_STORE_COMPLIANCE_DIR="$TMP_DIR/playbook" MOCK_MODE=clear \
    bash "$0" --path "$TMP_DIR/target" >/dev/null

  set +e
  APP_STORE_COMPLIANCE_DIR="$TMP_DIR/playbook" MOCK_MODE=blocked \
    bash "$0" --path "$TMP_DIR/target" >/dev/null 2>&1
  RC_BLOCKED=$?
  APP_STORE_COMPLIANCE_DIR="$TMP_DIR/playbook" MOCK_MODE=unchecked \
    bash "$0" --path "$TMP_DIR/target" >/dev/null 2>&1
  RC_UNCHECKED=$?
  APP_STORE_COMPLIANCE_DIR="$TMP_DIR/playbook" MOCK_MODE=unchecked \
    bash "$0" --path "$TMP_DIR/target" --allow-unchecked >/dev/null 2>&1
  RC_ALLOW_UNCHECKED=$?
  APP_STORE_COMPLIANCE_DIR="$TMP_DIR/playbook" MOCK_MODE=error \
    bash "$0" --path "$TMP_DIR/target" --allow-unchecked >/dev/null 2>&1
  RC_SCAN_ERROR=$?
  APP_STORE_COMPLIANCE_DIR="$TMP_DIR/playbook" MOCK_MODE=clear \
    bash "$0" --path "$TMP_DIR/no-such-dir" --allow-unchecked >/dev/null 2>&1
  RC_BAD_PATH=$?
  APP_STORE_COMPLIANCE_DIR="$TMP_DIR/missing" \
    bash "$0" --path "$TMP_DIR/target" >/dev/null 2>&1
  RC_MISSING=$?
  bash "$0" --platform >/dev/null 2>&1
  RC_MISSING_VAL=$?
  set -e

  [[ "$RC_BLOCKED" -eq 2 ]] || { echo "Expected exit 2 for blocked, got $RC_BLOCKED" >&2; exit 1; }
  [[ "$RC_UNCHECKED" -eq 1 ]] || { echo "Expected exit 1 for unchecked, got $RC_UNCHECKED" >&2; exit 1; }
  [[ "$RC_ALLOW_UNCHECKED" -eq 0 ]] || { echo "Expected exit 0 for --allow-unchecked, got $RC_ALLOW_UNCHECKED" >&2; exit 1; }
  [[ "$RC_SCAN_ERROR" -eq 1 ]] || { echo "Expected exit 1 for scan error even with --allow-unchecked, got $RC_SCAN_ERROR" >&2; exit 1; }
  [[ "$RC_BAD_PATH" -eq 1 ]] || { echo "Expected exit 1 for nonexistent --path, got $RC_BAD_PATH" >&2; exit 1; }
  [[ "$RC_MISSING" -eq 1 ]] || { echo "Expected exit 1 for missing playbook, got $RC_MISSING" >&2; exit 1; }
  [[ "$RC_MISSING_VAL" -eq 1 ]] || { echo "Expected exit 1 for missing --platform value, got $RC_MISSING_VAL" >&2; exit 1; }
  echo "check-store-compliance self-test: PASS (8 cases)"
  exit 0
fi

GUARD_REL="agent-os/hooks/app-store-compliance-guard.sh"
if [[ "$BOOTSTRAP" -eq 1 && ! -f "$PLAYBOOK_DIR/$GUARD_REL" ]]; then
  if [[ -e "$PLAYBOOK_DIR" ]]; then
    echo "NOT CHECKED: '$PLAYBOOK_DIR' already exists without '$GUARD_REL'." >&2
    echo "Remove or repair that directory first, then re-run with --bootstrap." >&2
    exit 1
  fi
  PARENT_DIR="$(dirname "$PLAYBOOK_DIR")"
  mkdir -p "$PARENT_DIR"
  STAGE_DIR=$(mktemp -d "$PARENT_DIR/.app-store-compliance.XXXXXX")
  trap 'rm -rf "$STAGE_DIR"' EXIT
  git init "$STAGE_DIR" >/dev/null
  git -C "$STAGE_DIR" remote add origin "$PLAYBOOK_URL"
  git -C "$STAGE_DIR" fetch --depth 1 origin "$PINNED_SHA"
  git -C "$STAGE_DIR" checkout --detach "$PINNED_SHA" >/dev/null
  if [[ ! -f "$STAGE_DIR/$GUARD_REL" ]]; then
    echo "Bootstrap failed: '$GUARD_REL' missing in fetched commit $PINNED_SHA." >&2
    exit 1
  fi
  mv "$STAGE_DIR" "$PLAYBOOK_DIR"
  trap - EXIT
fi

if [[ "$UPDATE" -eq 1 && -d "$PLAYBOOK_DIR/.git" ]]; then
  git -C "$PLAYBOOK_DIR" fetch --depth 1 origin main
  git -C "$PLAYBOOK_DIR" checkout --detach FETCH_HEAD >/dev/null
fi

GUARD="$PLAYBOOK_DIR/$GUARD_REL"
if [[ ! -f "$GUARD" ]]; then
  echo "NOT CHECKED: app-store-compliance playbook not found at '$PLAYBOOK_DIR'." >&2
  echo "Install pinned playbook once with:" >&2
  echo "  ./scripts/check-store-compliance.sh --bootstrap" >&2
  exit 1
fi

TARGETS=()
if [[ -n "$CUSTOM_PATH" ]]; then
  TARGETS+=("$CUSTOM_PATH")
else
  case "$PLATFORM" in
    ios)
      TARGETS+=("$REPO_ROOT/apps/ios")
      ;;
    android)
      TARGETS+=("$REPO_ROOT/apps/android")
      ;;
    both)
      TARGETS+=("$REPO_ROOT/apps/ios" "$REPO_ROOT/apps/android")
      ;;
    *)
      echo "Invalid --platform '$PLATFORM' (expected: ios, android, or both)" >&2
      exit 1
      ;;
  esac
fi

WORST_RC=0
for target in "${TARGETS[@]}"; do
  if [[ ! -d "$target" ]]; then
    echo "NOT CHECKED: target directory '$target' does not exist." >&2
    if [[ "$WORST_RC" -lt 1 ]]; then
      WORST_RC=1
    fi
    continue
  fi
  echo "=== App Store / Play Compliance Scan: $target ==="
  set +e
  SCAN_OUT=$(bash "$GUARD" "$target" 2>&1)
  rc=$?
  set -e
  printf '%s\n' "$SCAN_OUT"

  if [[ "$rc" -eq 2 ]]; then
    WORST_RC=2
  elif [[ "$rc" -ne 0 ]]; then
    if [[ "$ALLOW_UNCHECKED" -eq 1 ]] && printf '%s\n' "$SCAN_OUT" | grep -qiE 'No iOS or Android project|No ios or android folder'; then
      echo "Info: scan returned NOT CHECKED ($rc) for scaffold-only '$target' (--allow-unchecked set)."
    elif [[ "$WORST_RC" -lt 1 ]]; then
      WORST_RC=1
    fi
  fi
done

echo ""
echo "Manual pre-submission checklist : $PLAYBOOK_DIR/docs/PRE-SUBMISSION-CHECKLIST.md"
echo "App Review Notes template       : $PLAYBOOK_DIR/templates/REVIEW-NOTES-TEMPLATE.md"
exit "$WORST_RC"
