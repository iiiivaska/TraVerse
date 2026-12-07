#!/usr/bin/env bash
set -euo pipefail

REPO_ROOT=$(git rev-parse --show-toplevel)
chmod +x "$REPO_ROOT/.githooks/pre-commit" \
         "$REPO_ROOT/.githooks/commit-msg" \
         "$REPO_ROOT/.githooks/pre-push" \
         "$REPO_ROOT/scripts/arch-council.py" \
         "$REPO_ROOT/scripts/check-readme-sync.py" \
         "$REPO_ROOT/scripts/check-secrets.py" \
         "$REPO_ROOT/scripts/check-store-compliance.sh" \
         "$REPO_ROOT/scripts/check-pr-merge-gate.py" \
         "$REPO_ROOT/scripts/codex-pr-review.sh" \
         "$REPO_ROOT/scripts/context-budget.py" \
         "$REPO_ROOT/scripts/orchestrator-handoff.py" \
         "$REPO_ROOT/scripts/pr-screenshot.sh" \
         "$REPO_ROOT/scripts/sync-main.sh" \
         "$REPO_ROOT/.agents/hooks/secret-guard.py" \
         "$REPO_ROOT/.agents/hooks/session-sync.py" \
         "$REPO_ROOT/.agents/hooks/context-watch.py"

git -C "$REPO_ROOT" config core.hooksPath .githooks
echo "Git hooks enabled (core.hooksPath = .githooks) across this repository and all linked worktrees."
