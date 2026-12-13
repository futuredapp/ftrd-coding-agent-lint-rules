#!/bin/sh
# Managed by app.futured.lint: ./gradlew futuredLintSync writes this file, do not edit it.
# Runs the SwiftLint release the Futured config is made for, so Xcode, the terminal and CI report the same findings.
# The first run downloads it to ~/Library/Caches/app.futured.lint. Arguments go to swiftlint, the default is `lint`.
# https://github.com/futuredapp/ftrd-coding-agent-lint-rules#4-swiftlint
set -eu

VERSION="0.65.1"
# The digest of portable_swiftlint.zip in the GitHub release.
SHA256="c1e429b0599cf1b516f369a2d9ec04eaf0e436f3c12b637df8851fa52ff694d0"

cd "$(dirname "$0")"
DIR="$HOME/Library/Caches/app.futured.lint/swiftlint-$VERSION"
SWIFTLINT="$DIR/swiftlint"

if [ ! -x "$SWIFTLINT" ]; then
  echo "Downloading SwiftLint $VERSION to $DIR"
  TMP="$(mktemp -d)"
  trap 'rm -rf "$TMP"' EXIT
  if ! curl --fail --silent --show-error --location --retry 3 --output "$TMP/swiftlint.zip" \
    "https://github.com/realm/SwiftLint/releases/download/$VERSION/portable_swiftlint.zip"; then
    echo "error: could not download SwiftLint $VERSION. Check the network."
    exit 1
  fi
  if ! echo "$SHA256  $TMP/swiftlint.zip" | shasum -a 256 --check --status; then
    echo "error: the downloaded SwiftLint $VERSION does not match its SHA-256."
    exit 1
  fi
  unzip -q "$TMP/swiftlint.zip" -d "$TMP/unzipped"
  mkdir -p "$DIR"
  # Rename within the folder, so a build running at the same time never sees half a file.
  mv "$TMP/unzipped/swiftlint" "$SWIFTLINT.$$"
  mv -f "$SWIFTLINT.$$" "$SWIFTLINT"
fi

if [ $# -eq 0 ]; then
  set -- lint
fi
# SwiftLint passes everything with its default config when it cannot load the Futured config, so check its output.
STATUS=0
OUTPUT="$("$SWIFTLINT" "$@" 2>&1)" || STATUS=$?
if [ -n "$OUTPUT" ]; then
  echo "$OUTPUT"
fi
if echo "$OUTPUT" | grep -q "Falling back to default configuration"; then
  echo "error: SwiftLint could not load the Futured config. Check the parent_config URL in .swiftlint.yml and the network."
  exit 1
fi
exit "$STATUS"
