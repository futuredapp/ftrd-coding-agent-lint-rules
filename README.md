# ftrd-coding-agent-lint-rules

Shared Futured lint rules and strict team configuration for ktlint, detekt, Konsist and SwiftLint.
Every Futured Kotlin Multiplatform project uses the same rules and the same config, so code written by people and by coding agents is checked the same way.

The artifacts are on Maven Central under the group `app.futured.lint`.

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

## How strict it is

- detekt: every finding fails the build, and `warningsAsErrors: true` also fails it on config warnings such as a deprecated key.
- ktlint: every violation fails `ktlintCheck`; projects must not set `ignoreFailures`.
- SwiftLint: `strict: true` turns warnings into errors, and `force_cast` and `force_try` are errors again.
- Konsist: a broken rule fails the test.

## Use it in a project

Requirements: JDK 17, Gradle 8.14 or newer, Kotlin 2.2 or newer.
The examples use version `0.1.0`; pick the latest from the [releases](https://github.com/futuredapp/ftrd-coding-agent-lint-rules/releases).
`sample/` shows the whole setup; it reads the rules from Maven Local, which `scripts/verify.sh` fills.

### 1. Repository

The artifacts are on Maven Central, so `mavenCentral()` in `settings.gradle.kts` is enough. No token is needed.

### 2. Sync the config files

```sh
git clone https://github.com/futuredapp/ftrd-coding-agent-lint-rules
ftrd-coding-agent-lint-rules/scripts/install.sh <project-dir> [ios-dir]
```

- `.editorconfig` gets the team block between marker lines.
  Put project settings below the block; for ktlint the later section wins.
- `<ios-dir>/.swiftlint-futured.yml` is the team SwiftLint file.
  The script creates `<ios-dir>/.swiftlint.yml` with `parent_config: .swiftlint-futured.yml` and `strict: true` if it is missing.
  `strict: true` must stay in the project file, because SwiftLint ignores it in a parent config.

Run the script again to update; it replaces only the managed parts.
For a pinned version, take `futured.editorconfig` and `swiftlint-futured.yml` from that GitHub Release instead.
GitHub strips the leading dot from release files, so save them as `.editorconfig` (inside the marker block) and `<ios-dir>/.swiftlint-futured.yml`.

### 3. ktlint and detekt

The rules are built for detekt `2.0.0-alpha.7`.
detekt 1 does not load them, so use the detekt version from this example.

```kotlin
plugins {
    id("org.jlleitschuh.gradle.ktlint") version "14.2.0"
    id("dev.detekt") version "2.0.0-alpha.7"
}

val futuredDetektConfig by configurations.creating { isCanBeConsumed = false }

dependencies {
    ktlintRuleset("app.futured.lint:ktlint-rules:0.1.0")
    detektPlugins("app.futured.lint:detekt-rules:0.1.0")
    futuredDetektConfig("app.futured.lint:detekt-config:0.1.0@yml")
}

ktlint {
    version.set("1.8.0")
    ignoreFailures.set(false)
}

detekt {
    buildUponDefaultConfig.set(true)
    // Team config first, project config second: keys in the project file win.
    config.setFrom(futuredDetektConfig, rootDir.resolve("config/detekt.yml"))
}
```

### 4. Konsist

Add a JVM test module, depend on `app.futured.lint:konsist-rules:0.1.0` and extend the base class:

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

## Develop

```sh
scripts/verify.sh
```

The script needs JDK 17 and `swiftlint` on `PATH`, and takes about 1 minute.
It builds and tests the rules, publishes them to Maven Local and syncs the config files into `sample/`.
Then it proves three things:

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
3. `.github/workflows/release.yml` runs `scripts/verify.sh`, signs the artifacts and publishes version `X.Y.Z` to Maven Central.
4. It then creates a GitHub Release with generated notes and attaches `futured.editorconfig` and `swiftlint-futured.yml`.

The workflow needs these repository secrets: `MAVEN_CENTRAL_REPOSITORY_USERNAME`, `MAVEN_CENTRAL_REPOSITORY_PASSWORD`, `GPG_SIGNING_PRIVATE_KEY` and `GPG_SIGNING_PASSWORD`.
Maven Central never lets you change or delete a published version.
To fix a release, push a new patch tag.
Local builds use `0.1.0-SNAPSHOT` from `gradle.properties`.

## Not done yet

- A Gradle plugin that replaces the manual Gradle setup and `install.sh`.
- Real rules. The test rule shows where each kind of rule goes.

## License

[MIT](LICENSE)
