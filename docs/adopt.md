# Adopt Futured lint in an existing project

Steps for a coding agent that moves a Futured Kotlin Multiplatform project to the shared lint setup:
the Gradle plugin `app.futured.lint` (ktlint and detekt), Konsist and SwiftLint.
The [README](../README.md) is the source of truth for every snippet; this file is the order, the checks and the traps.

Use the version in this file's URL, `blob/vX.Y.Z/docs/adopt.md`. On `main`, use the latest [release](https://github.com/futuredapp/ftrd-coding-agent-lint-rules/releases).

## How to work

- One pull request, one commit per step below, so a reviewer reads each step on its own.
  Step 3 has two commits, and a step that changes nothing, often 1 or 5, has none.
  Split a step into a pull request of its own only when it is large, such as a `ktlintFormat` over hundreds of files, or needs another reviewer, such as the iOS part.
- Each step ends **green**: the check named in it passes. Move on only then.
- **Compile** means the build the CI runs, in debug variants, such as `./gradlew assembleDebug` and the iOS framework the app links.
  Release builds take far longer and check nothing more here.
- Keep what the project means: formatting and lint fixes change no behaviour. Every override and every suppression carries its reason.
- **Stop and ask** the person at each point marked so below. Bring the facts: what you found, the options and the one you'd pick.

## 1. Survey

Read the project and write down, for the pull request description:

- Kotlin and Gradle versions, and the JDK that runs Gradle.
- Where detekt and ktlint are applied (a lint convention plugin, `buildSrc`, each module, and the included builds such as `convention-plugins` or `build-logic`),
  their versions, extra `detektPlugins`, and the task that merges detekt reports.
- `config/detekt.yml` and any other detekt or ktlint config, `.editorconfig`, and baselines.
- The task the CI runs for lint (in the template, `lintCheck`) and how it picks modules.
- Root `allprojects {}` or `subprojects {}` blocks, and `org.gradle.configureondemand` in `gradle.properties`.
- Konsist: a module that runs it, and its tests.
- `iosApp/.swiftlint.yml`, the Xcode Run Script that runs SwiftLint and the folder it runs in, and `swiftlint version`.
- Project docs and agent files that name lint commands or config: the README, `AGENTS.md` or `CLAUDE.md`, agent skills, git hooks.

Done when each item has an answer. **Stop and ask** when Kotlin, Gradle or the JDK is older than the [requirements](../README.md#requirements),
or when the project applies detekt rule sets of its own that the team config doesn't have.

## 2. The Gradle plugin

Follow [Repositories](../README.md#1-repositories) and [ktlint and detekt: the Gradle plugin](../README.md#2-ktlint-and-detekt-the-gradle-plugin),
including the list for a project that moves from its own setup.

- The plugin replaces the project's detekt and ktlint plugins, their versions, their config blocks and its report merge task.
  Remove them from every build: the root, `buildSrc` and each included build.
- Move each change the project made in `config/detekt.yml` to `config/lint-overrides.yml`, with a `# reason:` comment, and delete `config/detekt.yml`.
  Keep only changes against the [team config](../detekt-config/detekt.yml): a key with the team's value is no override.
  Config-level keys such as `build.maxIssues` and `config.warningsAsErrors` don't move; the team config and the plugin set how detekt fails.
  detekt 2 renamed some keys; detekt fails on a key it doesn't know and names it.
  A changed limit of `CyclomaticComplexMethod` moves to `futured` › `DecisionComplexMethod`, which replaces that rule, see [detekt overrides](../README.md#detekt).
- Add the Konsist test module and run it from `lintCheck`, as in [Konsist](../README.md#3-konsist).
  The plugin fails every lint task while no module runs Konsist, so it comes in now; its findings wait for step 5.
- In `lintCheck`, the detekt plugin id is `dev.detekt`, see [Every lint tool runs](../README.md#every-lint-tool-runs).
- With `iosApp/.swiftlint.yml`: put the `parent_config` URL and `strict: true` on top and keep only the project's own keys below, as in [SwiftLint](../README.md#4-swiftlint).
  Replace the Xcode build phase that runs SwiftLint with the Run Script from the README, with its `cd` set to the folder of `.swiftlint.yml` and its first line kept.
  `futuredLintCheck` fails every lint task until the file loads the team config and an Xcode project has the Run Script; the findings wait for step 6.
- Run `./gradlew futuredLintSync`. It writes the team block into `.editorconfig`. Keep the project's own sections below the block.

The rule "a key with the team's value is no override" holds for `.editorconfig` and `.swiftlint.yml` too: delete such keys.

Green: `./gradlew futuredLintCheck` passes. Expect `ktlintCheck`, `detekt` and Konsist to report findings until steps 3 to 5.

## 3. ktlint

Run `./gradlew --continue ktlintFormat` and commit the result alone. Then fix by hand what it can't, in a second commit.

- A comment inside a `when` branch trips `blank-line-between-when-conditions`; move it above the branch or into it.
- A file rename that `filename` asks for is fine. When the file has top-level declarations, its JVM class (`FooKt`) is renamed too:
  search the Swift code and Java callers for the old name.
- On macOS a rename that only changes case leaves stale build outputs; run the next check with `--rerun-tasks`.
- **Stop and ask** before you change code the project copied from a library.

Green: `./gradlew ktlintCheck` passes and the project compiles.

## 4. detekt

Fix the findings that are quick and safe, then run `./gradlew detektBaseline` for the rest and commit `config/detekt-baseline/`.
See [Adopt it in an existing project](../README.md#adopt-it-in-an-existing-project): a baseline holds old findings, and new code must pass.

- When `UseCaseShape` reports use cases that follow another naming scheme, set the project's suffixes with `nameSuffixes`,
  see [detekt overrides](../README.md#detekt), instead of baselining each class.
- A suppression needs a reason that is true. When you don't know why the code is so, leave the finding to the baseline.

Green: `./gradlew detekt` passes and the project compiles.

## 5. Konsist

Run `./gradlew :konsistTest:test`. Konsist has no baseline, so each finding is fixed in the code or recorded with its reason, see [Override the team config](../README.md#override-the-team-config).
Fix a finding when the fix is local, such as a rename or a moved file.
**Stop and ask** before a fix that changes the architecture, and before you switch a whole rule off.

Green: `./gradlew lintCheck` passes. The plugin fails it while `lintCheck` skips detekt, ktlint or Konsist in any module, so green here means every tool ran.

## 6. SwiftLint

Only when the project has `iosApp/.swiftlint.yml`. The Run Script from step 2 fails the iOS build until this step is done.
Fix the findings, and write a baseline for the rest, see [Adopt it in an existing project](../README.md#adopt-it-in-an-existing-project).

- Drop the project's `opt_in_rules` that the team config already enables.
- A severity change such as `force_cast: warning` does nothing, because `strict: true` fails on warnings too.
- A rule block replaces the team's block for that rule, see [SwiftLint overrides](../README.md#swiftlint).
- Fix findings by hand and leave the rest to the baseline. `swiftlint --fix` rewrites code across the app.
- Use the SwiftLint version the CI uses, see [SwiftLint config by URL](../README.md#swiftlint-config-by-url); another version writes another baseline.

Green: in the folder of `.swiftlint.yml`, `swiftlint lint --baseline swiftlint-baseline.json` passes, and so does the Run Script in an iOS build.

## 7. Finish

1. Run what the CI runs: `./gradlew lintCheck`, the project's tests and a debug build of each app. All green.
2. Check that the CI still calls `lintCheck`. When it calls other lint tasks, point it at `lintCheck`.
3. Update the project docs and agent files from the survey to the new commands and config files.
4. Write the pull request description: the survey, each override and switched-off rule with its reason,
   and the size of each baseline: the `<ID>` entries in `config/detekt-baseline/` and the entries in `swiftlint-baseline.json`.
