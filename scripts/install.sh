#!/usr/bin/env bash
# Syncs the Futured team lint config files into a project.
#
# Usage: scripts/install.sh <project-dir> [ios-dir]
#   ios-dir is relative to project-dir and defaults to iosApp.
#
# What it writes:
#   <project>/.editorconfig: the team ktlint block between marker lines; the rest of the file is the project's.
#   <project>/<ios-dir>/.swiftlint-futured.yml: the team SwiftLint config, whole file.
#   <project>/<ios-dir>/.swiftlint.yml: created only if missing, with `parent_config: .swiftlint-futured.yml`
#   and `strict: true` (SwiftLint ignores `strict` in a parent config, so it must live in the project file).
# Running it again replaces only the managed parts.
set -euo pipefail

if [[ $# -lt 1 ]]; then
  echo "Usage: $0 <project-dir> [ios-dir]" >&2
  exit 2
fi

KIT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
PROJECT_DIR="$(cd "$1" && pwd)"
IOS_DIR="$PROJECT_DIR/${2:-iosApp}"

BEGIN_MARKER="# >>> futured-lint: managed by ftrd-coding-agent-lint-rules, do not edit inside >>>"
END_MARKER="# <<< futured-lint <<<"

# 1. .editorconfig
EDITORCONFIG="$PROJECT_DIR/.editorconfig"
BLOCK_FILE="$(mktemp)"
OUT_FILE="$(mktemp)"
trap 'rm -f "$BLOCK_FILE" "$OUT_FILE"' EXIT
{
  echo "$BEGIN_MARKER"
  cat "$KIT_DIR/config/.editorconfig"
  echo "$END_MARKER"
} > "$BLOCK_FILE"

if [[ -f "$EDITORCONFIG" ]] && grep -qF "$BEGIN_MARKER" "$EDITORCONFIG"; then
  # Replace the old block in place and keep every project line around it.
  awk -v begin="$BEGIN_MARKER" -v end="$END_MARKER" -v block="$BLOCK_FILE" '
    $0 == begin { while ((getline line < block) > 0) print line; skipping = 1; next }
    $0 == end { skipping = 0; next }
    !skipping { print }
  ' "$EDITORCONFIG" > "$OUT_FILE"
else
  # Put the block first so project sections below it win. The block already sets root = true.
  {
    cat "$BLOCK_FILE"
    if [[ -f "$EDITORCONFIG" ]]; then
      echo
      echo "# Project settings. Sections below override the Futured block above."
      grep -vE '^[[:space:]]*root[[:space:]]*=' "$EDITORCONFIG" || true
    fi
  } > "$OUT_FILE"
fi
cp "$OUT_FILE" "$EDITORCONFIG"
echo "Updated $EDITORCONFIG"

# 2. SwiftLint
if [[ -d "$IOS_DIR" ]]; then
  cp "$KIT_DIR/config/swiftlint/.swiftlint-futured.yml" "$IOS_DIR/.swiftlint-futured.yml"
  echo "Updated $IOS_DIR/.swiftlint-futured.yml"
  if [[ ! -f "$IOS_DIR/.swiftlint.yml" ]]; then
    cat > "$IOS_DIR/.swiftlint.yml" <<'YAML'
parent_config: .swiftlint-futured.yml
# Every warning fails the build. SwiftLint ignores this key in a parent config, so it lives here.
strict: true

# Project settings. Keys below override the Futured config.
YAML
    echo "Created $IOS_DIR/.swiftlint.yml"
  else
    if ! grep -q '^parent_config: .swiftlint-futured.yml' "$IOS_DIR/.swiftlint.yml"; then
      echo "Warning: add 'parent_config: .swiftlint-futured.yml' as the first line of $IOS_DIR/.swiftlint.yml" >&2
    fi
    if ! grep -q '^strict: true' "$IOS_DIR/.swiftlint.yml"; then
      echo "Warning: add 'strict: true' to $IOS_DIR/.swiftlint.yml so warnings fail the build" >&2
    fi
  fi
else
  echo "Skipped SwiftLint: $IOS_DIR does not exist"
fi
