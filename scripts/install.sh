#!/usr/bin/env bash
# Syncs the Futured team ktlint config into a project.
#
# Usage: scripts/install.sh <project-dir>
#
# What it writes:
#   <project>/.editorconfig: the team ktlint block between marker lines; the rest of the file is the project's.
# Running it again replaces only the managed block.
# SwiftLint needs no sync: the project's .swiftlint.yml loads the team config by URL, see the README.
set -euo pipefail

if [[ $# -lt 1 ]]; then
  echo "Usage: $0 <project-dir>" >&2
  exit 2
fi

KIT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
PROJECT_DIR="$(cd "$1" && pwd)"

BEGIN_MARKER="# >>> futured-lint: managed by ftrd-coding-agent-lint-rules, do not edit inside >>>"
END_MARKER="# <<< futured-lint <<<"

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

