# ftrd-coding-agent-lint-rules

Shared Futured lint rules and strict team configuration for ktlint, detekt, Konsist and SwiftLint.
Every Futured Kotlin Multiplatform project uses the same rules and the same config, so code written by people and by coding agents is checked the same way.

The artifacts are on Maven Central under the group `app.futured.lint`.

**Status:** early. The team configs are complete and strict.
The Futured custom rules are only a test rule for now, which proves that each tool loads them; real rules come next.

## What is in the repository

| Path | Published as | What it is |
| --- | --- | --- |
| `gradle-plugin/` | plugin `app.futured.lint` (`app.futured.lint:gradle-plugin`) | Applies ktlint and detekt with the rules and the team config, and pins their versions |
| `ktlint-rules/` | `app.futured.lint:ktlint-rules` | ktlint rule set `futured` |
| `detekt-rules/` | `app.futured.lint:detekt-rules` | detekt rule set `futured`, enabled by its bundled `config/config.yml` |
| `detekt-config/detekt.yml` | `app.futured.lint:detekt-config@yml` | Team detekt config, which the plugin loads |
| `konsist-rules/` | `app.futured.lint:konsist-rules` | `FuturedArchitectureTests` base class |
| `config/.editorconfig` | synced by `scripts/install.sh` | Team ktlint config |
| `swiftlint-config/swiftlint.yml` | `app.futured.lint:swiftlint-config@yml` | Team SwiftLint config with the `futured_*` custom rules, which a project's `.swiftlint.yml` loads by URL |
| `sample/` | not published | A consuming project used by `scripts/verify.sh` |

## How strict it is

- detekt: every finding fails the build, and `warningsAsErrors: true` also fails it on config warnings such as a deprecated key.
- ktlint: every violation fails `ktlintCheck`.
- SwiftLint: `strict: true` turns warnings into errors, and `force_cast` and `force_try` are errors again.
- Konsist: a broken rule fails the test.

## Use it in a project

### Requirements

| What | Version | Tested with |
| --- | --- | --- |
| Kotlin | 2.2 or newer | 2.2.21 and 2.4.0 |
| Gradle | 8.14 or newer | 8.14.3 and 9.3.1 |
| JDK that runs Gradle | 17 or newer | 17 |

The plugin pins the lint tools, so the project must not declare its own versions of them:
detekt `2.0.0-alpha.7`, ktlint `1.8.0` through ktlint-gradle `14.2.0`, and the Futured rules at the plugin's version.
It only adds lint tasks and puts nothing on the app's classpath, so the app's own libraries are not affected.
`konsist-rules` brings Konsist `1.0.0-beta.1` and JUnit `5.13.4` into the Konsist test module.

The examples use version `0.1.0`; pick the latest from the [releases](https://github.com/futuredapp/ftrd-coding-agent-lint-rules/releases).
`sample/` shows the whole setup; it reads the plugin and the rules from Maven Local, which `scripts/verify.sh` fills.

### 1. Repositories

The plugin and the rules are on Maven Central, and the plugin needs ktlint-gradle from the Gradle Plugin Portal.
No token is needed.

```kotlin
// settings.gradle.kts
pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}
dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}
```

### 2. Sync the ktlint config

```sh
git clone https://github.com/futuredapp/ftrd-coding-agent-lint-rules
ftrd-coding-agent-lint-rules/scripts/install.sh <project-dir>
```

`.editorconfig` gets the team block between marker lines.
Put project settings below the block; for ktlint the later section wins.

Run the script again to update; it replaces only the managed block.
For a pinned version, take `futured.editorconfig` from that GitHub Release instead.
GitHub strips the leading dot from release files, so paste its content inside the marker block of `.editorconfig`.

### 3. ktlint and detekt: the Gradle plugin

Apply `app.futured.lint` to every Kotlin module.
In a project with convention plugins, such as the KMP template, apply it in the lint convention plugin:

```toml
# gradle/libs.versions.toml
[versions]
futuredLint = "0.1.0"

[libraries]
gradlePlugin-futuredLint = { module = "app.futured.lint:gradle-plugin", version.ref = "futuredLint" }
```

```kotlin
// convention-plugins/build.gradle.kts: its repositories need gradlePluginPortal() and mavenCentral() too
dependencies {
    implementation(libs.gradlePlugin.futuredLint)
}

// convention-plugins/src/main/kotlin/conventions-lint.gradle.kts
plugins {
    id("app.futured.lint")
}
```

Without convention plugins, apply it in each module with `id("app.futured.lint") version "0.1.0"`.

The plugin sets up:

- detekt `2.0.0-alpha.7` with the `futured` rule set and the team config on top of detekt's default config.
  It checks `src/{main,commonMain,jvmMain,androidMain,appleMain,iosMain}/kotlin` and skips generated code.
  `./gradlew detekt` runs without type resolution, so the team config only uses rules that work without it.
- ktlint `1.8.0` with the `futured` rule set. It reads its config from `.editorconfig`.
- A detekt baseline per module, when its file exists, see [Adopt it in an existing project](#adopt-it-in-an-existing-project).
- `detektReportMerge` in the root project, which writes `build/reports/detekt/merged.xml`, for example for Danger.

When a project moves from its own setup to the plugin:

- Remove its detekt and ktlint plugins, their versions and its `detektReportMerge` task.
- Move its changes from `config/detekt.yml` to `config/lint-overrides.yml`, see below, and delete `config/detekt.yml`.

The plugin stops the build with the fix while a module still applies detekt 1 (`io.gitlab.arturbosch.detekt`) or while `config/detekt.yml` exists.

#### Project overrides

A project changes the team detekt config only in `config/lint-overrides.yml`, which detekt reads after the team config.
Say why on each change:

```yaml
naming:
  PackageNaming:
    # reason: `_template` is the scaffold that init_template.sh copies and renames.
    excludes: ['**/_template/**']
```

### 4. Konsist

Add a JVM test module, depend on `app.futured.lint:konsist-rules:0.1.0` and extend the base class:

```kotlin
class ArchitectureTest : FuturedArchitectureTests()
```

See `sample/konsistTest/build.gradle.kts` for the test task setup.

### 5. SwiftLint

`<ios-dir>/.swiftlint.yml` loads the team config from Maven Central, with the version in the URL.
`swiftlint-config` is published from version `0.2.0` on:

```yaml
parent_config: https://repo1.maven.org/maven2/app/futured/lint/swiftlint-config/0.2.0/swiftlint-config-0.2.0.yml
# Every warning fails the build. SwiftLint ignores this key in a parent config, so it lives here.
strict: true

# Project settings. Keys below override the Futured config.
```

Use the same version as `futuredLint` in `gradle/libs.versions.toml`.
A published version never changes, so a project gets new rules only when it bumps the URL.

SwiftLint downloads the file on the first run and caches it in `<ios-dir>/.swiftlint/RemoteConfigCache`, which it adds to `.gitignore` by itself.
When a later download fails, it uses the cache and prints a warning.
Without network and without a cache, or with a version that does not exist, it falls back to its default config.
It loses `strict: true` with it, so the run passes with warnings only.
SwiftLint has no option to fail instead, so the Run Script build phase checks its output.
It runs in Xcode and in CI through `xcodebuild`:

```sh
if test -d "/opt/homebrew/bin/"; then
  PATH="/opt/homebrew/bin/:${PATH}"
fi
export PATH

if ! which swiftlint >/dev/null; then
  echo "error: SwiftLint not installed, run: brew install swiftlint"
  exit 1
fi

# SwiftLint passes everything with its default config when it cannot load the Futured config.
output="$(swiftlint lint 2>&1)"
status=$?
echo "$output"
if echo "$output" | grep -q "Falling back to default configuration"; then
  echo "error: SwiftLint could not load the Futured config. Check the parent_config URL in .swiftlint.yml and the network."
  exit 1
fi
exit $status
```

#### Project overrides

Keys in the project `.swiftlint.yml` win over the team config. Say why on each change:

```yaml
disabled_rules:
  - conditional_returns_on_newline # reason: legacy screens, fixed module by module

type_name:
  # reason: generated API models use one-letter names.
  min_length: 1
  max_length: 50
```

A rule block in the project file replaces the team block for that rule, it does not merge with it.
Copy every key of the team block you want to keep: above, leaving out `max_length` would drop the team's 50 for SwiftLint's default 40.

## Adopt it in an existing project

An existing project will have findings on day one. Accept the existing ones and fail only on new ones:

1. ktlint: run `./gradlew ktlintFormat` once, in its own pull request, and fix by hand what it cannot.
   Formatting needs no baseline.
2. detekt: run `./gradlew detektBaseline`.
   It writes `config/detekt-baseline/<module>.xml` for each module, for example `shared-ui.xml` for `:shared:ui`.
   Commit the files. From then on, findings listed there are ignored and any new finding fails the build.
3. SwiftLint 0.55 or newer: run `swiftlint lint --write-baseline swiftlint-baseline.json` once in `<ios-dir>`, commit the file,
   and run `swiftlint lint --baseline swiftlint-baseline.json` in the Xcode build phase and in CI.

A baseline may only shrink: fix the findings in it over time, and never regenerate it to make a new finding pass.

## Update to a new version

1. Bump `futuredLint` in `gradle/libs.versions.toml`. This updates the plugin, detekt, ktlint and every rule.
2. Set the same version twice in the `parent_config` URL in `<ios-dir>/.swiftlint.yml`.
3. Check out the matching tag of this repository, for example `git checkout v0.2.0`, and run `scripts/install.sh` again.
   It updates `.editorconfig`.

## Turn a rule off in one project

The examples use the test rule.

| Tool | Whole project | One place |
| --- | --- | --- |
| ktlint | `ktlint_futured_no-secret-trigger-word = disabled` below the managed block in `.editorconfig` | `@Suppress("ktlint:futured:no-secret-trigger-word")` |
| detekt | `futured:` > `NoSecretTriggerWord:` > `active: false` in `config/lint-overrides.yml` | `@Suppress("NoSecretTriggerWord")` |
| Konsist | Override the test in `ArchitectureTest` with both `@Test` and `@Disabled("reason")` | `@Suppress("konsist.no-secret-trigger-word")` |
| SwiftLint | `disabled_rules: [futured_no_secret_trigger_word]` in the project `.swiftlint.yml` | `// swiftlint:disable:next futured_no_secret_trigger_word` |

## Develop

```sh
scripts/verify.sh
```

The script needs JDK 17 and `swiftlint` on `PATH`, and takes about 1 minute.
It builds and tests the rules and the plugin, publishes them to Maven Local and syncs `.editorconfig` into `sample/`.
It also checks that `swiftlint-config` lands at the Maven path the `parent_config` URL names.
`sample/iosApp/.swiftlint.yml` loads the team SwiftLint config straight from `swiftlint-config/`, so the run tests the current version.
Then it proves three things in `sample/`:

1. The clean sample passes all four tools.
2. Each tool fails when `SECRET_LINT_TRIGGERING_WORD` appears in a class name, a string or a comment.
3. One ordinary finding fails detekt and one warning fails SwiftLint.

Every tool has one test rule that reports `SECRET_LINT_TRIGGERING_WORD` in code, names, strings and comments.
It only proves that the rules load; real rules come next.

| Tool | Rule id |
| --- | --- |
| ktlint | `futured:no-secret-trigger-word` |
| detekt | `futured` > `NoSecretTriggerWord` |
| Konsist | `no-secret-trigger-word` |
| SwiftLint | `futured_no_secret_trigger_word` |

To try it by hand, put the word anywhere in `sample/` and run `./gradlew -p sample check` or `swiftlint lint` in `sample/iosApp`.

## Release

1. Merge to `main` through a pull request; the `verify` check must pass.
2. Push a tag `vX.Y.Z` with a strict semantic version, for example `v0.2.0`.
   Only repository admins can create, move or delete tags.
3. `.github/workflows/release.yml` runs `scripts/verify.sh`, signs the artifacts and publishes version `X.Y.Z` of the rules, the team configs and the plugin to Maven Central.
4. It then creates a GitHub Release with generated notes and attaches `futured.editorconfig`.

The workflow needs these repository secrets: `MAVEN_CENTRAL_REPOSITORY_USERNAME`, `MAVEN_CENTRAL_REPOSITORY_PASSWORD`, `GPG_SIGNING_PRIVATE_KEY` and `GPG_SIGNING_PASSWORD`.
Maven Central never lets you change or delete a published version.
To fix a release, push a new patch tag.
Local builds use `0.1.0-SNAPSHOT` from `gradle.properties`.

## Not done yet

- A plugin task that writes `.editorconfig` and the version in the SwiftLint URL, and a check that fails when they differ from the plugin version.
  Then the plugin version pins all of them and `install.sh` goes away.
- A check that a detekt baseline only shrinks.
- Real rules. The test rule shows where each kind of rule goes.

## License

[MIT](LICENSE)
