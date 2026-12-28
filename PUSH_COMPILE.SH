#!/usr/bin/env bash
set -euo pipefail

REPO_SLUG="${REPO_SLUG:-4WS0M3C0D3R/ultimate-messaging}"
WORKFLOW="${WORKFLOW:-build.yml}"
VERSION_FILE=".last_version"

REPO_DIR="$(pwd)"
git config --global --add safe.directory "$REPO_DIR" 2>/dev/null || true

if [ ! -d ".git" ]; then
  echo "No .git directory found. Initializing..."
  git init -b main
  git remote add origin "https://github.com/${REPO_SLUG}.git" 2>/dev/null || git remote set-url origin "https://github.com/${REPO_SLUG}.git"
fi

if [ -f "$VERSION_FILE" ]; then
  LAST_VERSION="$(tr -d '[:space:]' < "$VERSION_FILE")"
else
  LAST_VERSION="$(git tag --sort=-v:refname | head -n 1 || true)"
  LAST_VERSION="${LAST_VERSION:-v1.0.0}"
fi

SUGGESTED_NEXT="$LAST_VERSION"
if [[ "$LAST_VERSION" =~ ^v?([0-9]+)\.([0-9]+)\.([0-9]+)$ ]]; then
  MAJOR="${BASH_REMATCH[1]}"
  MINOR="${BASH_REMATCH[2]}"
  PATCH="${BASH_REMATCH[3]}"
  SUGGESTED_NEXT="v${MAJOR}.${MINOR}.$((PATCH + 1))"
fi

print_changed_files() {
  if ! git rev-parse --verify HEAD >/dev/null 2>&1; then
    echo "Changed files (initial commit / untracked):"
    git status --short || true
    return
  fi

  local changes
  changes="$(git status --porcelain=v1)"
  if [ -z "$changes" ]; then
    echo "Changed files: none (working tree clean)"
    return
  fi

  echo "Changed files in working tree:"
  git status --short
  echo "Diff summary vs HEAD:"
  git diff --stat HEAD 2>/dev/null || true
}

echo "========================================"
echo "  Ultimate Messaging — Push & Release"
echo "  Repo:         $REPO_SLUG"
echo "  Last version: $LAST_VERSION"
echo "========================================"
print_changed_files
echo "----------------------------------------"
echo "What would you like to do?"
echo "  1) Commit & push to main (auto-triggers push CI)"
echo "  2) Commit, push & create NEW GitHub Release (single release CI)"
echo "  3) Trigger manual CI build only (no commit/release)"
echo "  4) Quit"
read -r -p "Choose [1-4]: " ACTION

COMMIT_MSG=""
RELEASE_TAG=""
DO_COMMIT=false
DO_PUSH=false
DO_RELEASE=false
DO_MANUAL_CI=false

case "$ACTION" in
  1) DO_COMMIT=true; DO_PUSH=true ;;
  2) DO_COMMIT=true; DO_PUSH=true; DO_RELEASE=true ;;
  3) DO_MANUAL_CI=true ;;
  4) echo "Aborted."; exit 0 ;;
  *) echo "Invalid choice. Exiting."; exit 1 ;;
esac

if [ "$DO_RELEASE" = true ]; then
  read -r -p "Enter new version tag [default: $SUGGESTED_NEXT]: " INPUT_TAG
  RELEASE_TAG="${INPUT_TAG:-$SUGGESTED_NEXT}"
  if [[ "$RELEASE_TAG" != v* ]]; then
    RELEASE_TAG="v${RELEASE_TAG}"
  fi
fi

if [ "$DO_COMMIT" = true ]; then
  DEFAULT_MSG="${RELEASE_TAG:+release: $RELEASE_TAG}"
  DEFAULT_MSG="${DEFAULT_MSG:-chore: update}"
  read -r -p "Commit message [default: $DEFAULT_MSG]: " INPUT_MSG
  COMMIT_MSG="${INPUT_MSG:-$DEFAULT_MSG}"

  echo "Staging & committing changes..."
  git add -A
  if git diff --cached --quiet; then
    echo "No new changes to commit."
  else
    echo "Staged files:"
    git diff --cached --name-status
    git commit -m "$COMMIT_MSG"
    echo "Committed files:"
    git show --stat --oneline HEAD
  fi
fi

if [ "$DO_PUSH" = true ]; then
  echo "Pushing to GitHub..."
  git push -u origin main
fi

if [ "$DO_RELEASE" = true ]; then
  echo "Creating and pushing tag: $RELEASE_TAG"
  git tag -f "$RELEASE_TAG"
  git push -f origin "$RELEASE_TAG"
  echo "$RELEASE_TAG" > "$VERSION_FILE"

  if command -v gh >/dev/null 2>&1; then
    if ! gh release view "$RELEASE_TAG" --repo "$REPO_SLUG" >/dev/null 2>&1; then
      echo "Creating GitHub Release: $RELEASE_TAG"
      gh release create "$RELEASE_TAG" \
        --repo "$REPO_SLUG" \
        --title "Ultimate Messaging $RELEASE_TAG" \
        --notes "$COMMIT_MSG"
    else
      echo "Release $RELEASE_TAG already exists."
    fi
  else
    echo "gh CLI not found. Tag pushed; open GitHub Releases to publish."
  fi
fi

if [ "$DO_MANUAL_CI" = true ]; then
  if command -v gh >/dev/null 2>&1; then
    echo "Triggering GitHub Actions workflow: $WORKFLOW"
    gh workflow run "$WORKFLOW" --repo "$REPO_SLUG"
    echo "Check progress at: https://github.com/${REPO_SLUG}/actions"
  else
    echo "gh CLI not found. Open https://github.com/${REPO_SLUG}/actions"
  fi
fi