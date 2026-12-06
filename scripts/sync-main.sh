#!/usr/bin/env bash
set -euo pipefail

# Safe, worktree-aware synchronization with `origin/main` so the coordinator
# and all Orca workers stay on the latest repository & harness state.
#
# Usage:
#   ./scripts/sync-main.sh [options]
#
# Options:
#   --check          Fetch origin/main (5-min throttle), auto fast-forward clean
#                    `main`, and report if a feature branch is behind (default)
#   --apply          Force-fetch origin/main and safely update the current clean
#                    branch (ff-only on main; rebase unpublished task branch;
#                    merge origin/main on already-published PR branch)
#   --force-fetch    Ignore the 5-minute fetch throttle
#   --json           Emit machine-readable JSON summary
#   -h, --help       Show this help

MODE="check"
FORCE_FETCH="false"
JSON_OUT="false"
THROTTLE_SECONDS=300

usage() {
  sed -n '3,18p' "$0" | sed 's/^# \{0,1\}//'
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --check)
      MODE="check"
      shift
      ;;
    --apply)
      MODE="apply"
      FORCE_FETCH="true"
      shift
      ;;
    --force-fetch)
      FORCE_FETCH="true"
      shift
      ;;
    --json)
      JSON_OUT="true"
      shift
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      echo "Unknown option: $1" >&2
      usage >&2
      exit 2
      ;;
  esac
done

REPO_ROOT=$(git rev-parse --show-toplevel)
GIT_COMMON_DIR=$(git rev-parse --git-common-dir)
STAMP_FILE="${GIT_COMMON_DIR}/sync-main-last-fetch"

# Ensure local .githooks are enabled across this repo and all linked worktrees
if [[ -d "$REPO_ROOT/.githooks" ]]; then
  CUR_HOOKS=$(git -C "$REPO_ROOT" config --get core.hooksPath 2>/dev/null || true)
  if [[ "$CUR_HOOKS" != ".githooks" ]]; then
    git -C "$REPO_ROOT" config core.hooksPath .githooks >/dev/null 2>&1 || true
  fi
fi

BRANCH=$(git -C "$REPO_ROOT" branch --show-current 2>/dev/null || echo "detached")
DIRTY_STATUS=$(git -C "$REPO_ROOT" status --porcelain 2>/dev/null || true)
IS_CLEAN="true"
[[ -n "$DIRTY_STATUS" ]] && IS_CLEAN="false"

# Decide whether to fetch origin/main (throttled in --check mode)
SHOULD_FETCH="true"
NOW=$(date +%s)
if [[ "$FORCE_FETCH" != "true" && -f "$STAMP_FILE" ]]; then
  LAST=$(cat "$STAMP_FILE" 2>/dev/null || echo 0)
  if [[ "$LAST" =~ ^[0-9]+$ ]] && (( NOW - LAST < THROTTLE_SECONDS )); then
    SHOULD_FETCH="false"
  fi
fi

FETCHED="false"
OFFLINE="false"
if [[ "$SHOULD_FETCH" == "true" ]]; then
  if GIT_TERMINAL_PROMPT=0 git -C "$REPO_ROOT" fetch --prune origin main --quiet 2>/dev/null; then
    FETCHED="true"
    printf '%s\n' "$NOW" > "$STAMP_FILE" 2>/dev/null || true
  else
    OFFLINE="true"
  fi
fi

# Verify origin/main exists locally before comparing
if ! git -C "$REPO_ROOT" rev-parse --verify origin/main >/dev/null 2>&1; then
  if [[ "$JSON_OUT" == "true" ]]; then
    SYNC_BRANCH="$BRANCH" SYNC_CLEAN="$IS_CLEAN" python3 - <<'PY'
import json, os
print(json.dumps({
    "branch": os.environ["SYNC_BRANCH"],
    "clean": os.environ["SYNC_CLEAN"].lower() == "true",
    "fetched": False,
    "offline": True,
    "updated": False,
    "conflict": False,
    "behind_before": 0,
    "behind": 0,
    "ahead": 0,
    "harness_changed": [],
    "message": "origin/main not available locally",
}))
PY
  else
    echo "sync-main: origin/main ref not available (offline or no remote)." >&2
  fi
  exit 0
fi

BEHIND_BEFORE=$(git -C "$REPO_ROOT" rev-list --count HEAD..origin/main 2>/dev/null || echo 0)
AHEAD_BEFORE=$(git -C "$REPO_ROOT" rev-list --count origin/main..HEAD 2>/dev/null || echo 0)

# Identify changed harness/governance files on origin/main relative to HEAD
HARNESS_FILES_RAW=""
if (( BEHIND_BEFORE > 0 )); then
  HARNESS_FILES_RAW=$(git -C "$REPO_ROOT" diff --name-only HEAD..origin/main -- \
    AGENTS.md CONTEXT.md PRODUCT.md SECURITY.md CONTRIBUTING.md \
    .agents .claude .codex .gemini .cursor .githooks .github scripts docs/agents docs/design 2>/dev/null | head -n 20 || true)
fi

UPDATED="false"
CONFLICT="false"
ACTION_MSG=""

if (( BEHIND_BEFORE > 0 )); then
  if [[ "$BRANCH" == "main" && "$IS_CLEAN" == "true" ]]; then
    if git -C "$REPO_ROOT" merge --ff-only origin/main --quiet 2>/dev/null; then
      UPDATED="true"
      ACTION_MSG="Fast-forwarded main by ${BEHIND_BEFORE} commit(s) to $(git -C "$REPO_ROOT" rev-parse --short HEAD)."
    else
      ACTION_MSG="main has local commits (${AHEAD_BEFORE} ahead, ${BEHIND_BEFORE} behind origin/main); run 'git pull --rebase origin main' manually."
    fi
  elif [[ "$MODE" == "apply" ]]; then
    if [[ "$IS_CLEAN" != "true" ]]; then
      ACTION_MSG="Working tree on '${BRANCH}' has uncommitted changes (${BEHIND_BEFORE} commits behind origin/main); commit or stash before running --apply."
    elif [[ "$BRANCH" == "detached" ]]; then
      ACTION_MSG="Detached HEAD is ${BEHIND_BEFORE} commit(s) behind origin/main; checkout a branch before syncing."
    else
      # Unpublished branch -> rebase cleanly; already-published PR branch -> merge origin/main cleanly
      if git -C "$REPO_ROOT" rev-parse --verify '@{u}' >/dev/null 2>&1; then
        if git -C "$REPO_ROOT" merge --no-edit origin/main --quiet 2>/dev/null; then
          UPDATED="true"
          ACTION_MSG="Merged origin/main (+${BEHIND_BEFORE} commits) into published branch '${BRANCH}'."
        else
          git -C "$REPO_ROOT" merge --abort >/dev/null 2>&1 || true
          CONFLICT="true"
          ACTION_MSG="Merge conflict syncing '${BRANCH}' with origin/main (aborted cleanly; resolve conflicts manually)."
        fi
      else
        if git -C "$REPO_ROOT" rebase origin/main --quiet 2>/dev/null; then
          UPDATED="true"
          ACTION_MSG="Rebased unpublished branch '${BRANCH}' onto latest origin/main (+${BEHIND_BEFORE} commits)."
        else
          git -C "$REPO_ROOT" rebase --abort >/dev/null 2>&1 || true
          CONFLICT="true"
          ACTION_MSG="Rebase conflict syncing '${BRANCH}' with origin/main (aborted cleanly; resolve conflicts manually)."
        fi
      fi
    fi
  else
    ACTION_MSG="Branch '${BRANCH}' is ${BEHIND_BEFORE} commit(s) behind origin/main. Run './scripts/sync-main.sh --apply' to update."
  fi
else
  ACTION_MSG="Branch '${BRANCH}' is up to date with origin/main ($(git -C "$REPO_ROOT" rev-parse --short HEAD))."
fi

BEHIND_AFTER=$(git -C "$REPO_ROOT" rev-list --count HEAD..origin/main 2>/dev/null || echo 0)
AHEAD_AFTER=$(git -C "$REPO_ROOT" rev-list --count origin/main..HEAD 2>/dev/null || echo 0)

if [[ "$JSON_OUT" == "true" ]]; then
  SYNC_BRANCH="$BRANCH" \
  SYNC_CLEAN="$IS_CLEAN" \
  SYNC_FETCHED="$FETCHED" \
  SYNC_OFFLINE="$OFFLINE" \
  SYNC_UPDATED="$UPDATED" \
  SYNC_CONFLICT="$CONFLICT" \
  SYNC_BEHIND_BEFORE="$BEHIND_BEFORE" \
  SYNC_BEHIND="$BEHIND_AFTER" \
  SYNC_AHEAD="$AHEAD_AFTER" \
  SYNC_MSG="$ACTION_MSG" \
  SYNC_HARNESS="$HARNESS_FILES_RAW" \
  python3 - <<'PY'
import json, os

def b(k: str) -> bool:
    return os.environ.get(k, "false").lower() == "true"

harness = [line.strip() for line in os.environ.get("SYNC_HARNESS", "").splitlines() if line.strip()]
print(json.dumps({
    "branch": os.environ["SYNC_BRANCH"],
    "clean": b("SYNC_CLEAN"),
    "fetched": b("SYNC_FETCHED"),
    "offline": b("SYNC_OFFLINE"),
    "updated": b("SYNC_UPDATED"),
    "conflict": b("SYNC_CONFLICT"),
    "behind_before": int(os.environ["SYNC_BEHIND_BEFORE"]),
    "behind": int(os.environ["SYNC_BEHIND"]),
    "ahead": int(os.environ["SYNC_AHEAD"]),
    "harness_changed": harness,
    "message": os.environ["SYNC_MSG"],
}))
PY
else
  echo "sync-main: ${ACTION_MSG}"
  if [[ -n "$HARNESS_FILES_RAW" ]]; then
    echo "sync-main: harness/governance files updated on origin/main:"
    printf '%s\n' "$HARNESS_FILES_RAW" | sed 's/^/  - /'
  fi
fi

if [[ "$CONFLICT" == "true" ]]; then
  exit 1
fi
if [[ "$MODE" == "apply" && "$UPDATED" != "true" && "$BEHIND_AFTER" -gt 0 ]]; then
  exit 1
fi
exit 0
