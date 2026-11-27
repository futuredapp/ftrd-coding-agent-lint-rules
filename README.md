# ftrd-coding-agent-lint-rules

Part of [ftrd-coding-agent-system](https://github.com/futuredapp/ftrd-coding-agent-system).

Shared Futured lint rules and strict team configuration for ktlint, detekt, Konsist and SwiftLint.
The defaults come from [ftrd-coding-agent-kmp-template](https://github.com/futuredapp/ftrd-coding-agent-kmp-template).

## Check that it works

```sh
scripts/verify.sh
```

The script needs JDK 17 and `swiftlint` on `PATH`, and takes about 1 minute.
It builds and tests the rules, publishes them to Maven Local and syncs the config files into `sample/`.
Then it proves three things:

1. The clean sample passes all four tools.
2. Each tool fails when `SECRET_LINT_TRIGGERING_WORD` appears in a class name, a string or a comment.
3. One ordinary warning fails detekt and SwiftLint, so the warning threshold is zero.

To try it by hand, put the word anywhere in `sample/` and run `./gradlew -p sample check` or `swiftlint lint` in `sample/iosApp`.

## What is in the repository

| Path | Published as | What it is |
| --- | --- | --- |
| `ktlint-rules/` | `app.futured.lint:ktlint-rules` | ktlint rule set `futured` |
| `detekt-rules/` | `app.futured.lint:detekt-rules` | detekt rule set `futured`, enabled by its bundled `config/config.yml` |
| `detekt-config/detekt.yml` | `app.futured.lint:detekt-config@yml` | Team detekt config |
| `konsist-rules/` | `app.futured.lint:konsist-rules` | `FuturedArchitectureTests` base class |
| `config/.editorconfig` | synced by `scripts/install.sh` | Team ktlint config |
| `config/swiftlint/.swiftlint-futured.yml` | synced by `scripts/install.sh` | Team SwiftLint config with the `futured_*` custom rules |
| `sample/` | not published | A consuming project used by `scripts/verify.sh` |

Every tool has one test rule that reports `SECRET_LINT_TRIGGERING_WORD` in code, names, strings and comments:

| Tool | Rule id |
| --- | --- |
| ktlint | `futured:no-secret-trigger-word` |
| detekt | `futured` > `NoSecretTriggerWord` |
| Konsist | `no-secret-trigger-word` |
| SwiftLint | `futured_no_secret_trigger_word` |

## How strict it is

- detekt: `maxIssues: 0` and `warningsAsErrors: true`, so the first finding fails the build.
- ktlint: every violation fails `ktlintCheck`; projects must not set `ignoreFailures`.
- SwiftLint: `strict: true` turns warnings into errors, and `force_cast` and `force_try` are errors again.
- Konsist: a broken rule fails the test.

The rule selection is the template's.
Only the thresholds changed, plus the fixed `Previe` typo in the detekt config.

## Use it in a project

The artifacts are only in Maven Local for now (`./gradlew publishToMavenLocal`).
`sample/` is a full working example of every step below.

### 1. Sync the config files

```sh
<path-to-this-repo>/scripts/install.sh <project-dir> [ios-dir]
```

- `.editorconfig` gets the team block between marker lines.
  Put project settings below the block; for ktlint the later section wins.
- `<ios-dir>/.swiftlint-futured.yml` is the team SwiftLint file.
  The script creates `<ios-dir>/.swiftlint.yml` with `parent_config: .swiftlint-futured.yml` and `strict: true` if it is missing.
  `strict: true` must stay in the project file, because SwiftLint ignores it in a parent config.

Run the script again to update; it replaces only the managed parts.

### 2. ktlint and detekt

```kotlin
plugins {
    id("org.jlleitschuh.gradle.ktlint") version "14.2.0"
    id("io.gitlab.arturbosch.detekt") version "1.23.8"
}

val futuredDetektConfig by configurations.creating { isCanBeConsumed = false }

dependencies {
    ktlintRuleset("app.futured.lint:ktlint-rules:0.1.0-SNAPSHOT")
    detektPlugins("app.futured.lint:detekt-rules:0.1.0-SNAPSHOT")
    futuredDetektConfig("app.futured.lint:detekt-config:0.1.0-SNAPSHOT@yml")
}

ktlint {
    version.set("1.8.0")
    ignoreFailures.set(false)
}

detekt {
    buildUponDefaultConfig = true
    // Team config first, project config second: keys in the project file win.
    config.setFrom(futuredDetektConfig, rootDir.resolve("config/detekt.yml"))
}
```

### 3. Konsist

Add a JVM test module, depend on `app.futured.lint:konsist-rules` and extend the base class:

```kotlin
class ArchitectureTest : FuturedArchitectureTests()
```

See `sample/konsistTest/build.gradle.kts` for the test task setup.

## Turn a rule off in one project

| Tool | Whole project | One place |
| --- | --- | --- |
| ktlint | `ktlint_futured_no-secret-trigger-word = disabled` below the managed block in `.editorconfig` | `@Suppress("ktlint:futured:no-secret-trigger-word")` |
| detekt | `futured:` > `NoSecretTriggerWord:` > `active: false` in the project `config/detekt.yml` | `@Suppress("NoSecretTriggerWord")` |
| Konsist | Override the test in `ArchitectureTest` with both `@Test` and `@Disabled("reason")` | `@Suppress("konsist.no-secret-trigger-word")` |
| SwiftLint | `disabled_rules: [futured_no_secret_trigger_word]` in the project `.swiftlint.yml` | `// swiftlint:disable:next futured_no_secret_trigger_word` |

All eight switches in this table were tried by hand in `sample/`; `scripts/verify.sh` does not cover them yet.

## Not done yet

- Publishing to a shared Maven repository.
- The Gradle plugin and sync tasks from the full design, which replace the manual Gradle setup and `install.sh`.
- Real rules. The test rule shows where each kind of rule goes.
