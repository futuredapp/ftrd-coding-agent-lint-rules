#!/usr/bin/env bash
# Proves end to end that a consuming project (sample/) runs each tool with the team config and the Futured rules.
# It needs one Futured rule per tool, not every rule: each rule has its own unit test.
# Exit code 0 means every check passed. Needs JDK 17+ and swiftlint on PATH.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SAMPLE="$ROOT/sample"
# Assembled from two parts so this script does not trip the ktlint test rule if it ever scans it.
WORD="SECRET_LINT_""TRIGGERING_WORD"
KOTLIN_PROBE="$SAMPLE/app/src/main/kotlin/app/futured/sample/TriggerProbe.kt"
SWIFT_PROBE="$SAMPLE/iosApp/Sources/TriggerProbe.swift"
LOG="$(mktemp)"
FALLBACK_DIR="$(mktemp -d)"
trap 'rm -f "$KOTLIN_PROBE" "$SWIFT_PROBE" "$LOG"; rm -rf "$FALLBACK_DIR"' EXIT

step() { printf '\n==> %s\n' "$1"; }
fail() { printf 'FAIL: %s\n' "$1" >&2; exit 1; }
sample_gradle() { "$ROOT/gradlew" -p "$SAMPLE" --console=plain "$@"; }
swiftlint_sample() { (cd "$SAMPLE/iosApp" && swiftlint lint --quiet); }
# ktlint-gradle writes findings to a report file, not to the console, so print the report after the run.
KTLINT_REPORT="$SAMPLE/app/build/reports/ktlint/ktlintMainSourceSetCheck/ktlintMainSourceSetCheck.txt"
ktlint_sample() {
  local status=0
  rm -f "$KTLINT_REPORT"
  sample_gradle :app:ktlintCheck || status=$?
  cat "$KTLINT_REPORT" 2>/dev/null || true
  return "$status"
}

# expect_failure <label> <pattern> <minimum hits> <command...>
expect_failure() {
  local label="$1" pattern="$2" minimum="$3"
  shift 3
  if "$@" > "$LOG" 2>&1; then
    cat "$LOG"
    fail "$label passed, but the code breaks its rule"
  fi
  local hits
  hits="$(grep -c -- "$pattern" "$LOG" || true)"
  if (( hits < minimum )); then
    cat "$LOG"
    fail "$label failed, but reported '$pattern' $hits times, expected at least $minimum"
  fi
  echo "OK: $label reported '$pattern' $hits times"
}

# CI installs the SwiftLint pinned in this action. Another version can report differently, so say when they differ.
PINNED_SWIFTLINT="$(sed -n '/^  version:/,/default:/s/.*default: "\(.*\)"/\1/p' "$ROOT/.github/actions/setup-swiftlint/action.yml")"
LOCAL_SWIFTLINT="$(swiftlint version)"
echo "SwiftLint $LOCAL_SWIFTLINT"
if [[ "$LOCAL_SWIFTLINT" != "$PINNED_SWIFTLINT" ]]; then
  echo "WARNING: CI uses SwiftLint $PINNED_SWIFTLINT, see .github/actions/setup-swiftlint/action.yml. Results can differ."
fi

step "1/7 Build, test and publish the rules to Maven Local"
"$ROOT/gradlew" -p "$ROOT" --console=plain --quiet build publishToMavenLocal
# Projects load the SwiftLint config by URL, so the published file must sit at the Maven path the URL names.
VERSION="$(grep '^version=' "$ROOT/gradle.properties" | cut -d= -f2)"
PUBLISHED_SWIFTLINT="$HOME/.m2/repository/app/futured/lint/swiftlint-config/$VERSION/swiftlint-config-$VERSION.yml"
cmp -s "$ROOT/swiftlint-config/swiftlint.yml" "$PUBLISHED_SWIFTLINT" \
  || fail "$PUBLISHED_SWIFTLINT is missing or differs from swiftlint-config/swiftlint.yml"
echo "OK: swiftlint-config is published as $(basename "$PUBLISHED_SWIFTLINT")"

step "2/7 Sync the team .editorconfig into the sample"
sample_gradle --quiet futuredLintSync

step "3/7 Clean sample passes every tool"
sample_gradle --quiet --rerun-tasks check lintCheck || fail "clean sample failed Gradle check or lintCheck"
swiftlint_sample || fail "clean sample failed SwiftLint"
echo "OK: ktlint, detekt, Konsist and SwiftLint pass"

step "4/7 Add the trigger word in a class name, a string and a comment"
cat > "$KOTLIN_PROBE" <<KOTLIN
package app.futured.sample

// $WORD in a comment
class ${WORD}Holder {
    val text = "$WORD"
}
KOTLIN
echo "Wrote $KOTLIN_PROBE"

step "5/7 ktlint fails on the word"
# It reports the 3 places. detekt, Konsist and SwiftLint have real rules instead, checked in step 6.
expect_failure "ktlint" "futured:no-secret-trigger-word" 3 ktlint_sample

step "6/7 Strictness: one finding of each kind fails the build"
rm -f "$KOTLIN_PROBE" "$SWIFT_PROBE"
# MagicNumber is an ordinary detekt finding. detekt 2 fails the build on any finding.
# LoginCase breaks the Futured rule UseCaseShape: a use case named without the UseCase suffix.
cat > "$KOTLIN_PROBE" <<'KOTLIN'
package app.futured.sample

fun scale(value: Int): Int = value * 4242

interface UseCase<A, T>

class LoginCase : UseCase<Unit, Unit>
KOTLIN
# trailing_whitespace is a SwiftLint warning. strict: true makes it fatal.
printf 'struct TriggerProbe {}  \n' > "$SWIFT_PROBE"
expect_failure "detekt" "MagicNumber" 1 sample_gradle :app:detekt
expect_failure "detekt" "UseCaseShape" 1 sample_gradle :app:detekt
# Rules that need type resolution. detekt runs them only in a task with the compile classpath, which detekt runs.
cat > "$KOTLIN_PROBE" <<'KOTLIN'
package app.futured.sample

import kotlin.math.abs

annotation class Composable

annotation class ScreenPreviews

class TypeResolutionProbe {
    private val unused = 1

    private fun unusedFunction() = Unit

    fun many(a: Int, b: Int, c: Int, d: Int, e: Int, f: Int, g: Int) = a + b + c + d + e + f + g
}

@Composable
private fun unusedComposable() = Unit

@ScreenPreviews
@Composable
private fun screenPreview() = Unit
KOTLIN
for rule in UnusedImport UnusedPrivateProperty UnusedPrivateFunction LongParameterList; do
  expect_failure "detekt" "$rule" 1 sample_gradle :app:detekt
done
# The class stands above the functions, or FileDeclarationOrder would name unusedComposable in the log too.
# The log is the last run's. The Composable and the preview are top level, as in a Compose file.
# The IDE calls a private preview, so only the unused Composable is reported.
if ! grep -q "unusedComposable" "$LOG"; then
  cat "$LOG"
  fail "detekt didn't report the private Composable that nothing calls"
fi
if grep -q "screenPreview" "$LOG"; then
  cat "$LOG"
  fail "detekt reported a private preview, which the IDE calls"
fi
echo "OK: detekt reported the unused private Composable, not the private preview"
expect_failure "SwiftLint" "trailing_whitespace" 1 swiftlint_sample
# A TODO without its Jira ticket and a suppression without its reason. The clean sample has both with them.
cat > "$KOTLIN_PROBE" <<'KOTLIN'
package app.futured.sample

// TODO read the factor from the config
@Suppress("MagicNumber")
fun scale(value: Int): Int = value * 4242
KOTLIN
cat > "$SWIFT_PROBE" <<'SWIFT'
import Foundation

// TODO read the hosts from the config
struct TriggerProbe {
    let hosts = ["www.futured.app"]
    // swiftlint:disable:next force_unwrapping
    var host: String { hosts.first! }
}
SWIFT
expect_failure "detekt" "ForbiddenComment" 1 sample_gradle :app:detekt
expect_failure "detekt" "SuppressWithReason" 1 sample_gradle :app:detekt
expect_failure "SwiftLint" "futured_todo_with_ticket" 1 swiftlint_sample
expect_failure "SwiftLint" "futured_disable_with_reason" 1 swiftlint_sample
rm -f "$SWIFT_PROBE"
# A screen contract without the Component that implements it breaks the first real Konsist rule.
cat > "$KOTLIN_PROBE" <<'KOTLIN'
package app.futured.sample.ui.probe

interface ProbeScreen
KOTLIN
expect_failure "Konsist" "screen-has-component" 1 sample_gradle :konsistTest:test

step "7/7 SwiftLint says when it can't load the team config"
# With a parent_config it can't download and no cache, SwiftLint passes with its default config.
# The Run Script in the README fails the build on this message, so a SwiftLint that rewords it would switch that check off.
# Version 0.0.0 of swiftlint-config does not exist.
printf 'parent_config: https://repo1.maven.org/maven2/app/futured/lint/swiftlint-config/0.0.0/swiftlint-config-0.0.0.yml\nstrict: true\n' \
  > "$FALLBACK_DIR/.swiftlint.yml"
printf 'struct FallbackProbe {}\n' > "$FALLBACK_DIR/FallbackProbe.swift"
(cd "$FALLBACK_DIR" && swiftlint lint) > "$LOG" 2>&1 || true
grep -q "Falling back to default configuration" "$LOG" \
  || { cat "$LOG"; fail "SwiftLint no longer prints 'Falling back to default configuration'; update the Run Script in the README"; }
echo "OK: SwiftLint prints the message the Run Script checks"

printf '\nAll checks passed.\n'
