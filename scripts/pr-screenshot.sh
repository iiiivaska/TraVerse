#!/usr/bin/env bash
set -euo pipefail

# Upload a local screenshot to the private repo's orphan `pr-assets` branch
# without touching the caller's working tree or bloating `main`, and print
# the GitHub-renderable Markdown image snippet for PR descriptions.
#
# Usage:
#   ./scripts/pr-screenshot.sh <folder-slug> <local-image-path> [caption]
# Example:
#   ./scripts/pr-screenshot.sh issue-12 /tmp/fog-reveal.png "Fog reveal after ride"

if [[ $# -lt 2 || $# -gt 3 ]]; then
  echo "Usage: $0 <folder-slug> <local-image-path> [caption]" >&2
  exit 2
fi

SLUG="$1"
IMG_PATH="$2"
CAPTION="${3:-$(basename "$IMG_PATH")}"

if [[ ! -f "$IMG_PATH" ]]; then
  echo "Error: file not found: $IMG_PATH" >&2
  exit 1
fi

case "${IMG_PATH##*.}" in
  png|PNG|jpg|JPG|jpeg|JPEG|webp|WEBP|gif|GIF) ;;
  *)
    echo "Error: unsupported image extension (use png, jpg, jpeg, webp, or gif): $IMG_PATH" >&2
    exit 1
    ;;
esac

# Sanitize slug and filename
SAFE_SLUG=$(printf '%s' "$SLUG" | tr -cs 'A-Za-z0-9._-' '-' | sed 's/^-//;s/-$//')
BASE_NAME=$(basename "$IMG_PATH" | tr -cs 'A-Za-z0-9._-' '-')
STAMP=$(date -u +%Y%m%d-%H%M%S)
DEST_REL="${SAFE_SLUG}/${STAMP}-${BASE_NAME}"

REPO_ROOT=$(git rev-parse --show-toplevel)
REMOTE_URL=$(git -C "$REPO_ROOT" remote get-url origin)

# Derive GitHub web base URL (supports https and ssh remotes)
GH_WEB=$(printf '%s' "$REMOTE_URL" | sed -E 's#^git@github\.com:#https://github.com/#; s#\.git$##')

TMP_DIR=$(mktemp -d)
cleanup() {
  git -C "$REPO_ROOT" worktree remove --force "$TMP_DIR" >/dev/null 2>&1 || true
  rm -rf "$TMP_DIR"
}
trap cleanup EXIT

if git -C "$REPO_ROOT" ls-remote --exit-code --heads origin pr-assets >/dev/null 2>&1; then
  git -C "$REPO_ROOT" fetch origin pr-assets:refs/remotes/origin/pr-assets --quiet
  git -C "$REPO_ROOT" worktree add --detach "$TMP_DIR" refs/remotes/origin/pr-assets --quiet
  git -C "$TMP_DIR" checkout -B pr-assets refs/remotes/origin/pr-assets --quiet
else
  git -C "$REPO_ROOT" worktree add --orphan -b pr-assets "$TMP_DIR" --quiet
  printf '# PR Verification Screenshots\n\nOrphan branch storing private PR review screenshots so `main` stays binary-free.\n' > "$TMP_DIR/README.md"
  git -C "$TMP_DIR" add README.md
fi

mkdir -p "$TMP_DIR/$(dirname "$DEST_REL")"
cp "$IMG_PATH" "$TMP_DIR/$DEST_REL"
git -C "$TMP_DIR" add "$DEST_REL"
git -C "$TMP_DIR" commit -m "assets: add PR screenshot ${DEST_REL}" --quiet

# Push with one rebase retry in case parallel agents upload simultaneously
if ! git -C "$TMP_DIR" push origin pr-assets --quiet 2>/dev/null; then
  git -C "$TMP_DIR" fetch origin pr-assets --quiet
  git -C "$TMP_DIR" rebase origin/pr-assets --quiet
  git -C "$TMP_DIR" push origin pr-assets --quiet
fi

echo "![${CAPTION}](${GH_WEB}/blob/pr-assets/${DEST_REL}?raw=true)"
