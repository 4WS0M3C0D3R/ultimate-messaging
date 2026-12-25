#!/usr/bin/env bash
set -euo pipefail

REPO_SLUG="${REPO_SLUG:-4WS0M3C0D3R/ultimate-messaging}"
WORKFLOW="${WORKFLOW:-build.yml}"
COMMIT_MSG="${1:-chore: update and trigger CI build}"

REPO_DIR="$(pwd)"
git config --global --add safe.directory "$REPO_DIR" 2>/dev/null || true

if [ ! -d ".git" ]; then
  echo "No .git directory found. Initializing..."
  git init -b main
  git remote add origin "https://github.com/${REPO_SLUG}.git" 2>/dev/null || git remote set-url origin "https://github.com/${REPO_SLUG}.git"
fi

echo "Staging & committing changes..."
git add -A
if git diff --cached --quiet; then
  echo "No new changes to commit."
else
  git commit -m "$COMMIT_MSG"
fi

echo "Pushing to GitHub..."
git push -u origin main

if command -v gh >/dev/null 2>&1; then
  echo "Triggering GitHub Actions workflow: $WORKFLOW"
  gh workflow run "$WORKFLOW" --repo "$REPO_SLUG"
  echo "Watching workflow run..."
  gh run watch --repo "$REPO_SLUG"
else
  echo "gh CLI not found. Open https://github.com/${REPO_SLUG}/actions to trigger/watch the build."
fi
