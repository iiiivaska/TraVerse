#!/usr/bin/env bash
set -euo pipefail

# Idempotent provisioner for TraVerse GitHub Actions workflow PR permissions
# and GitHub Environments (internal, staging, production).
# Safe by default (--dry-run); pass --apply to execute gh api mutations.

REPO="iiiivaska/TraVerse"
REVIEWER="iiiivaska"
REVIEWER_ID=""
MODE=""
SELF_TEST=0
GH_BIN="${GH_BIN:-gh}"

usage() {
  cat <<'EOF'
Usage: ./scripts/setup-github-environments.sh [options]

Idempotently configures:
  1. Actions workflow permissions (default_workflow_permissions=read,
     can_approve_pull_request_reviews=true) required by release-please.
  2. GitHub Environments:
     - internal   (no reviewers; branches: main, release/v*, hotfix/v*)
     - staging    (no reviewers; branches: main, release/v*, hotfix/v*; tags: v*)
     - production (Required Reviewer: <reviewer>, prevent_self_review=false;
                   branches: main, release/v*, hotfix/v*; tags: v*)

Options:
  --dry-run              Preview planned API calls without mutating GitHub (default)
  --apply                Execute idempotent gh api mutations against GitHub
  --repo <owner/name>    Target GitHub repository (default: iiiivaska/TraVerse)
  --reviewer <login>     Production Required Reviewer GitHub login (default: iiiivaska)
  --reviewer-id <id>     Optional numeric GitHub user ID (skips users/<login> lookup)
  --gh-bin <path>        Override gh CLI binary (default: $GH_BIN or gh)
  --self-test            Run built-in offline verification checks
  -h, --help             Show this help
EOF
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --dry-run)
      if [[ "$MODE" == "apply" ]]; then
        echo "ERROR: --dry-run and --apply are mutually exclusive." >&2
        exit 1
      fi
      MODE="dry-run"
      shift
      ;;
    --apply)
      if [[ "$MODE" == "dry-run" ]]; then
        echo "ERROR: --dry-run and --apply are mutually exclusive." >&2
        exit 1
      fi
      MODE="apply"
      shift
      ;;
    --repo)
      [[ $# -ge 2 ]] || { echo "ERROR: --repo requires a value." >&2; exit 1; }
      REPO="$2"
      shift 2
      ;;
    --reviewer)
      [[ $# -ge 2 ]] || { echo "ERROR: --reviewer requires a value." >&2; exit 1; }
      REVIEWER="$2"
      shift 2
      ;;
    --reviewer-id)
      [[ $# -ge 2 ]] || { echo "ERROR: --reviewer-id requires a value." >&2; exit 1; }
      REVIEWER_ID="$2"
      shift 2
      ;;
    --gh-bin)
      [[ $# -ge 2 ]] || { echo "ERROR: --gh-bin requires a value." >&2; exit 1; }
      GH_BIN="$2"
      shift 2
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
      echo "ERROR: Unknown argument: $1" >&2
      usage >&2
      exit 1
      ;;
  esac
done

MODE="${MODE:-dry-run}"

if [[ "$SELF_TEST" -eq 1 ]]; then
  SCRIPT_PATH="${BASH_SOURCE[0]}"
  OUT="$("$SCRIPT_PATH" --dry-run --repo "iiiivaska/TraVerse" --reviewer "iiiivaska" --reviewer-id 424242)"
  grep -q "repos/iiiivaska/TraVerse/actions/permissions/workflow" <<<"$OUT"
  grep -q '"can_approve_pull_request_reviews": true' <<<"$OUT"
  grep -q '"default_workflow_permissions": "read"' <<<"$OUT"
  grep -q "repos/iiiivaska/TraVerse/environments/internal" <<<"$OUT"
  grep -q "repos/iiiivaska/TraVerse/environments/staging" <<<"$OUT"
  grep -q "repos/iiiivaska/TraVerse/environments/production" <<<"$OUT"
  grep -q '"prevent_self_review": false' <<<"$OUT"
  grep -q '"id": 424242' <<<"$OUT"
  if "$SCRIPT_PATH" --dry-run --apply >/dev/null 2>&1; then
    echo "FAIL: --dry-run --apply should be rejected" >&2
    exit 1
  fi
  if "$SCRIPT_PATH" --repo "invalid repo" >/dev/null 2>&1; then
    echo "FAIL: invalid repo should be rejected" >&2
    exit 1
  fi
  echo "setup-github-environments self-test: PASS"
  exit 0
fi

if [[ ! "$REPO" =~ ^[A-Za-z0-9._-]+/[A-Za-z0-9._-]+$ ]]; then
  echo "ERROR: Invalid --repo '$REPO' (expected owner/name)." >&2
  exit 1
fi

if [[ ! "$REVIEWER" =~ ^[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?$ ]]; then
  echo "ERROR: Invalid --reviewer '$REVIEWER' (expected GitHub login)." >&2
  exit 1
fi

if [[ -n "$REVIEWER_ID" && ! "$REVIEWER_ID" =~ ^[1-9][0-9]*$ ]]; then
  echo "ERROR: Invalid --reviewer-id '$REVIEWER_ID' (expected positive integer)." >&2
  exit 1
fi

if ! command -v python3 >/dev/null 2>&1; then
  echo "ERROR: python3 is required to build/parse JSON payloads." >&2
  exit 1
fi

if [[ "$MODE" == "apply" ]]; then
  if ! command -v "$GH_BIN" >/dev/null 2>&1; then
    echo "ERROR: gh CLI not found ('$GH_BIN'). Install GitHub CLI first." >&2
    exit 1
  fi
  if ! "$GH_BIN" auth status >/dev/null 2>&1; then
    echo "ERROR: gh CLI is not authenticated. Run 'gh auth login' first." >&2
    exit 1
  fi
fi

build_workflow_perms_json() {
  python3 -c '
import json
print(json.dumps({
    "default_workflow_permissions": "read",
    "can_approve_pull_request_reviews": True,
}, indent=2))
'
}

build_environment_json() {
  local env_name="$1"
  local reviewer_id_arg="$2"
  python3 - "$env_name" "$reviewer_id_arg" <<'PY'
import json, sys

env_name = sys.argv[1]
reviewer_id_raw = sys.argv[2]

reviewers = []
if env_name == "production":
    rid = int(reviewer_id_raw) if reviewer_id_raw.isdigit() else reviewer_id_raw
    reviewers = [{"type": "User", "id": rid}]

payload = {
    "wait_timer": 0,
    "prevent_self_review": False,
    "reviewers": reviewers,
    "deployment_branch_policy": {
        "protected_branches": False,
        "custom_branch_policies": True,
    },
}
print(json.dumps(payload, indent=2))
PY
}

build_policy_json() {
  local policy_type="$1"
  local pattern="$2"
  python3 - "$policy_type" "$pattern" <<'PY'
import json, sys
print(json.dumps({"name": sys.argv[2], "type": sys.argv[1]}))
PY
}

policy_exists_in_json() {
  local list_json="$1"
  local policy_type="$2"
  local pattern="$3"
  python3 - "$list_json" "$policy_type" "$pattern" <<'PY'
import json, sys

raw, wanted_type, wanted_name = sys.argv[1].strip(), sys.argv[2], sys.argv[3]
decoder = json.JSONDecoder()
idx = 0
while idx < len(raw):
    while idx < len(raw) and raw[idx].isspace():
        idx += 1
    if idx >= len(raw):
        break
    page, idx = decoder.raw_decode(raw, idx)
    pages = page if isinstance(page, list) else [page]
    for obj in pages:
        if not isinstance(obj, dict):
            continue
        for entry in obj.get("branch_policies") or []:
            entry_type = entry.get("type") or "branch"
            if entry_type == wanted_type and entry.get("name") == wanted_name:
                sys.exit(0)
sys.exit(1)
PY
}

resolve_reviewer_id() {
  if [[ -n "$REVIEWER_ID" ]]; then
    printf '%s\n' "$REVIEWER_ID"
    return 0
  fi
  if [[ "$MODE" == "dry-run" ]]; then
    printf '<resolve:users/%s>\n' "$REVIEWER"
    return 0
  fi
  local resolved=""
  resolved="$("$GH_BIN" api "users/${REVIEWER}" --jq '.id')"
  if [[ ! "$resolved" =~ ^[1-9][0-9]*$ ]]; then
    echo "ERROR: Failed to resolve numeric GitHub user ID for '${REVIEWER}' (got '${resolved}')." >&2
    exit 1
  fi
  printf '%s\n' "$resolved"
}

apply_or_preview_put() {
  local endpoint="$1"
  local payload="$2"
  if [[ "$MODE" == "dry-run" ]]; then
    echo "[dry-run] PUT ${endpoint}"
    printf '%s\n' "$payload"
  else
    echo "[apply] PUT ${endpoint}"
    printf '%s\n' "$payload" | "$GH_BIN" api --method PUT "$endpoint" --input - >/dev/null
  fi
}

sync_branch_policies() {
  local env_name="$1"
  shift
  local policies=("$@")
  local endpoint="repos/${REPO}/environments/${env_name}/deployment-branch-policies"
  local existing_json="{}"

  if [[ "$MODE" == "apply" ]]; then
    existing_json="$("$GH_BIN" api --paginate "$endpoint" 2>/dev/null || echo '{}')"
  fi

  local spec policy_type pattern payload
  for spec in "${policies[@]}"; do
    policy_type="${spec%%:*}"
    pattern="${spec#*:}"
    payload="$(build_policy_json "$policy_type" "$pattern")"
    if [[ "$MODE" == "dry-run" ]]; then
      echo "[dry-run] POST ${endpoint} ${payload}"
    else
      if policy_exists_in_json "$existing_json" "$policy_type" "$pattern"; then
        echo "[skip] ${env_name} policy already exists: ${policy_type}:${pattern}"
      else
        echo "[apply] POST ${endpoint} ${payload}"
        printf '%s\n' "$payload" | "$GH_BIN" api --method POST "$endpoint" --input - >/dev/null
      fi
    fi
  done
}

echo "=== TraVerse GitHub Environments Setup (mode=${MODE}, repo=${REPO}) ==="

RESOLVED_REVIEWER_ID="$(resolve_reviewer_id)"
if [[ "$MODE" == "dry-run" && -z "$REVIEWER_ID" ]]; then
  echo "[dry-run] GET users/${REVIEWER} --jq '.id' -> ${RESOLVED_REVIEWER_ID}"
else
  echo "[info] Production reviewer: ${REVIEWER} (id=${RESOLVED_REVIEWER_ID}, prevent_self_review=false)"
fi

echo ""
echo "--- Step 1: Actions workflow permissions ---"
WORKFLOW_PERMS_PAYLOAD="$(build_workflow_perms_json)"
apply_or_preview_put "repos/${REPO}/actions/permissions/workflow" "$WORKFLOW_PERMS_PAYLOAD"

echo ""
echo "--- Step 2: GitHub Environments (internal, staging, production) ---"

INTERNAL_PAYLOAD="$(build_environment_json "internal" "")"
apply_or_preview_put "repos/${REPO}/environments/internal" "$INTERNAL_PAYLOAD"
sync_branch_policies "internal" \
  "branch:main" \
  "branch:release/v*" \
  "branch:hotfix/v*"

STAGING_PAYLOAD="$(build_environment_json "staging" "")"
apply_or_preview_put "repos/${REPO}/environments/staging" "$STAGING_PAYLOAD"
sync_branch_policies "staging" \
  "branch:main" \
  "branch:release/v*" \
  "branch:hotfix/v*" \
  "tag:v*"

PRODUCTION_PAYLOAD="$(build_environment_json "production" "$RESOLVED_REVIEWER_ID")"
apply_or_preview_put "repos/${REPO}/environments/production" "$PRODUCTION_PAYLOAD"
sync_branch_policies "production" \
  "branch:main" \
  "branch:release/v*" \
  "branch:hotfix/v*" \
  "tag:v*"

echo ""
if [[ "$MODE" == "dry-run" ]]; then
  echo "Dry-run complete. Re-run with --apply to provision GitHub Environments."
else
  echo "GitHub Environments & workflow permissions provisioned successfully."
fi
