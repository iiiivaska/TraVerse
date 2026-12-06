#!/usr/bin/env bash
set -euo pipefail

# Cross-model local AI PR reviewer powered by OpenAI Codex CLI on the user's
# logged-in ChatGPT subscription quota (NEVER uses OPENAI_API_KEY API billing).
#
# Usage:
#   ./scripts/codex-pr-review.sh [options]
#
# Options:
#   --base <ref>      Git base ref to diff against (default: origin/main)
#   --model <model>   Codex model name (default: gpt-6.2-sol)
#   --effort <level>  Reasoning effort: low|medium|high|xhigh (default: high)
#   --pr <number>     Optional GitHub PR number (includes PR context; required with --post)
#   --post            Post the generated Russian review to GitHub PR #<number>
#   -h, --help        Show this help

BASE="origin/main"
MODEL="gpt-6.2-sol"
EFFORT="high"
PR_NUM=""
POST_TO_GH="false"

usage() {
  sed -n '3,16p' "$0" | sed 's/^# \{0,1\}//'
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --base)
      BASE="${2:?Missing value for --base}"
      shift 2
      ;;
    --model)
      MODEL="${2:?Missing value for --model}"
      shift 2
      ;;
    --effort)
      EFFORT="${2:?Missing value for --effort}"
      shift 2
      ;;
    --pr)
      PR_NUM="${2:?Missing value for --pr}"
      shift 2
      ;;
    --post)
      POST_TO_GH="true"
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

if [[ "$POST_TO_GH" == "true" && -z "$PR_NUM" ]]; then
  echo "Error: --post requires --pr <number>" >&2
  exit 2
fi

if ! command -v codex >/dev/null 2>&1; then
  echo "Error: codex CLI is not installed or not in PATH." >&2
  exit 1
fi

REPO_ROOT=$(git rev-parse --show-toplevel)
GUIDELINES_FILE="$REPO_ROOT/docs/agents/review-guidelines.md"
if [[ ! -f "$GUIDELINES_FILE" ]]; then
  echo "Error: review guidelines not found at $GUIDELINES_FILE" >&2
  exit 1
fi

# Verify base ref resolves and diff is non-empty
if ! git rev-parse --verify "$BASE" >/dev/null 2>&1; then
  echo "Error: base ref '$BASE' does not exist locally (try 'git fetch origin')." >&2
  exit 1
fi

DIFF_STAT=$(git diff --stat "${BASE}...HEAD")
if [[ -z "$DIFF_STAT" ]]; then
  echo "No committed diff between ${BASE} and HEAD — nothing to review." >&2
  exit 0
fi

TMP_DIR=$(mktemp -d)
trap 'rm -rf "$TMP_DIR"' EXIT
PROMPT_FILE="$TMP_DIR/prompt.md"
OUT_FILE="$TMP_DIR/review.md"
POST_FILE="$TMP_DIR/post.md"

PR_CONTEXT=""
if [[ -n "$PR_NUM" ]] && command -v gh >/dev/null 2>&1; then
  PR_CONTEXT=$(gh pr view "$PR_NUM" --json number,title,body,url --jq '"PR #\(.number): \(.title)\nURL: \(.url)\n\nPR Description:\n\(.body)"' 2>/dev/null || true)
fi

COMMITS=$(git log --oneline "${BASE}..HEAD")

cat > "$PROMPT_FILE" <<EOF
Ты — независимый кросс-модельный ревьюер проекта TraVerse (модель ${MODEL}).
Твоя задача: провести строгое, предметное ревью изменений между \`${BASE}\` и \`HEAD\`.

## Обязательные шаги (только чтение — не изменяй файлы!)
1. Прочитай \`docs/agents/review-guidelines.md\`, \`AGENTS.md\`, \`CONTEXT.md\` и \`SECURITY.md\` (а также затронутые ADR/спеки при необходимости).
2. Изучи полный diff командой \`git diff ${BASE}...HEAD\` и при необходимости открой изменённые файлы целиком для понимания контекста.
3. Оцени изменения строго по шкале **[P0]**, **[P1]**, **[P2]** и правилам анти-шума из \`docs/agents/review-guidelines.md\`.
4. Пиши финальный отчёт строго на **русском языке** в формате из раздела 4 \`docs/agents/review-guidelines.md\`. Если P0/P1 нет — так и напиши, не выдумывай придирки.

## Контекст ветки
- Base: \`${BASE}\`
- Head: \`$(git rev-parse --short HEAD)\` (\`$(git branch --show-current || echo detached)\`)
- Коммиты:
\`\`\`text
${COMMITS}
\`\`\`
- Изменённые файлы:
\`\`\`text
${DIFF_STAT}
\`\`\`
EOF

if [[ -n "$PR_CONTEXT" ]]; then
  cat >> "$PROMPT_FILE" <<EOF

## Контекст PR
${PR_CONTEXT}
EOF
fi

echo "Running cross-model Codex review (${MODEL}, effort=${EFFORT}, ChatGPT account quota)..." >&2

STDERR_LOG="$TMP_DIR/codex.stderr"

# Explicitly unset OPENAI_API_KEY so Codex ALWAYS uses the logged-in ChatGPT
# subscription OAuth quota rather than paid OpenAI API billing.
if ! env -u OPENAI_API_KEY codex exec \
  -m "$MODEL" \
  -c "model_reasoning_effort=\"${EFFORT}\"" \
  -c 'approval_policy="never"' \
  -s read-only \
  --ephemeral \
  -C "$REPO_ROOT" \
  -o "$OUT_FILE" \
  - < "$PROMPT_FILE" >/dev/null 2>"$STDERR_LOG"; then
  echo "Error: Codex review failed. Diagnostics:" >&2
  tail -n 40 "$STDERR_LOG" >&2 || true
  exit 1
fi

if [[ ! -s "$OUT_FILE" ]]; then
  echo "Error: Codex review produced empty output." >&2
  exit 1
fi

# Secret-scan the review output before displaying or posting to GitHub
python3 "$REPO_ROOT/scripts/check-secrets.py" --text-stdin < "$OUT_FILE"

cat "$OUT_FILE"

if [[ "$POST_TO_GH" == "true" ]]; then
  cat > "$POST_FILE" <<EOF
## AI Code Review (\`Codex · ${MODEL}\`)

<!-- ai-review:codex-local head=$(git rev-parse --short HEAD) -->

$(cat "$OUT_FILE")
EOF
  python3 "$REPO_ROOT/scripts/check-secrets.py" --text-stdin < "$POST_FILE"
  if ! gh pr review "$PR_NUM" --comment --body-file "$POST_FILE" 2>/dev/null; then
    gh pr comment "$PR_NUM" --body-file "$POST_FILE"
  fi
  echo "Posted AI review to PR #${PR_NUM}." >&2
fi
