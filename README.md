# ftrd-coding-agent-lint-rules

Shared Futured lint rules and strict team configuration for ktlint, detekt, Konsist and SwiftLint.
Every Futured Kotlin Multiplatform project uses the same rules and the same config, so code written by people and by coding agents is checked the same way.

The artifacts are on Maven Central under the group `app.futured.lint`.

**Status:** early. The team configs are complete and strict.
ktlint has a test rule, which proves that it loads the Futured rules.
The first real rules are the detekt rules `UseCaseShape` and `SuppressWithReason`, the Konsist rule `screen-has-component`
and the SwiftLint rules `futured_todo_with_ticket` and `futured_disable_with_reason`; more come next.

## What it checks

| Tool | Checks | How a project gets it |
| --- | --- | --- |
| ktlint | Kotlin formatting | Gradle plugin `app.futured.lint`, config in `.editorconfig` |
| detekt | Kotlin code smells, complexity and likely bugs | Gradle plugin `app.futured.lint`, team `detekt.yml` |
| Konsist | Architecture rules that need several files at once, as JUnit tests | Library `konsist-rules` in a test module |
| SwiftLint | Swift formatting and code smells | `iosApp/.swiftlint.yml` loads the team config by URL |

Every finding fails the build:

- detekt: `warningsAsErrors: true` also fails it on config warnings such as a deprecated key.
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
detekt `2.0.0-alpha.8`, ktlint `1.8.0` through ktlint-gradle `14.2.0`, and the Futured rules at the plugin's version.
It only adds lint tasks and puts nothing on the app's classpath, so the app's own libraries are not affected.

The examples use version `0.2.0`; pick the latest from the [releases](https://github.com/futuredapp/ftrd-coding-agent-lint-rules/releases).
`sample/` shows the whole setup.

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

### 2. ktlint and detekt: the Gradle plugin

Apply `app.futured.lint` to every Kotlin module.
In a project with convention plugins, such as the KMP template, apply it in the lint convention plugin:

```toml
# gradle/libs.versions.toml
[versions]
futuredLint = "0.2.0"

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

Without convention plugins, apply it in each module with `id("app.futured.lint") version "0.2.0"`.

The plugin sets up:

- detekt with the `futured` rule set and the team config on top of detekt's default config.
  It checks `src/{main,commonMain,jvmMain,androidMain,appleMain,iosMain}/kotlin` and skips generated code.
  `./gradlew detekt` runs without type resolution, so the team config only uses rules that work without it.
- ktlint with the `futured` rule set. It reads its config from `.editorconfig`.
- A detekt baseline per module, when its file exists, see [Adopt it in an existing project](#adopt-it-in-an-existing-project).
- `detektReportMerge` in the root project, which writes `build/reports/detekt/merged.xml`, for example for Danger.
- `futuredLintSync` and `futuredLintCheck` in the root project, for the team files, see below.

The `futured` detekt rule set:

| Rule | Checks |
| --- | --- |
| `UseCaseShape` | A class whose supertype is `UseCase` or `FlowUseCase` ends with `UseCase`, holds no `var` and has no public function besides its overrides |

`UseCaseShape` matches the supertype by name, so it needs no type resolution, and it skips use cases that extend a project base class.
A project with another naming scheme sets its suffixes in `config/lint-overrides.yml`:

```yaml
futured:
  UseCaseShape:
    # reason: the project names use cases *Case and *FlowCase
    nameSuffixes: ['UseCase', 'Case']
```

When a project moves from its own setup to the plugin:

- Remove its detekt and ktlint plugins, their versions and its `detektReportMerge` task.
- In a `lintCheck` task that picks modules by plugin id, as the template's `LintCheckTask` does, change `io.gitlab.arturbosch.detekt` to `dev.detekt`.
  Until then `lintCheck` skips detekt, and the plugin fails it, see [Every lint tool runs](#every-lint-tool-runs).
- Move its changes from `config/detekt.yml` to `config/lint-overrides.yml`, see [Override the team config](#override-the-team-config), and delete `config/detekt.yml`.
- Run `./gradlew futuredLintSync` and move `iosApp/.swiftlint.yml` to the team config, see [SwiftLint](#4-swiftlint).

The plugin stops the build with the fix while a module still applies detekt 1 (`io.gitlab.arturbosch.detekt`) or while `config/detekt.yml` exists.

#### Team files

Two team files live in the project's repository, because the IDE and Xcode read them from there:
the ktlint block in `.editorconfig` and the SwiftLint config URL in `iosApp/.swiftlint.yml`.
The plugin carries both for its version:

- `./gradlew futuredLintSync` writes the team block into `.editorconfig` between marker lines and the plugin version into the SwiftLint URL.
- `futuredLintCheck` runs before `check`, `detekt` and `ktlintCheck`.
  It fails while the block differs from the plugin's, while the SwiftLint URL has another version,
  or while `iosApp/.swiftlint.yml` does not load the team config with `strict: true`.
  The error says how to fix it.

A project without `iosApp/.swiftlint.yml` has only the `.editorconfig` part.

#### Every lint tool runs

A deleted line in `lintCheck`, or an old plugin id in it, would leave the build green with a tool skipped.
So the plugin checks the tasks a build runs before the first one starts:

- Whenever `futuredLintCheck` runs, a module must depend on `konsist-rules`, see [Konsist](#3-konsist).
- When `lintCheck` runs, it must include `detekt` and `ktlintCheck` of every module with the plugin and `test` of the Konsist module.
- A task left out on purpose with `-x`, as in `./gradlew lintCheck -x detekt`, is not required.

The error names the skipped tasks and how to add them.
`sample/build.gradle.kts` has a complete `lintCheck`.

### 3. Konsist

The Gradle plugin does not run Konsist.
Konsist rules are JUnit tests, and a project runs them in a JVM test module of its own.
The test reads the `.kt` files of the whole repository as source text, without compiling them,
so this one module checks every other module, `commonMain` and `iosMain` included.
`sample/konsistTest/` is the whole setup.

1. Add the library and JUnit to the version catalog:

   ```toml
   # gradle/libs.versions.toml
   [versions]
   futuredLint = "0.2.0"
   junit = "5.13.4"

   [libraries]
   futured-lint-konsistRules = { module = "app.futured.lint:konsist-rules", version.ref = "futuredLint" }
   junit-bom = { module = "org.junit:junit-bom", version.ref = "junit" }
   junit-jupiter = { module = "org.junit.jupiter:junit-jupiter" }
   junit-platform-launcher = { module = "org.junit.platform:junit-platform-launcher" }
   ```

   `konsist-rules` brings Konsist `1.0.0-beta.1` and the JUnit API with it.

2. Add the module to `settings.gradle.kts` with `include(":konsistTest")` and create `konsistTest/build.gradle.kts`:

   ```kotlin
   plugins {
       kotlin("jvm")
   }

   kotlin {
       jvmToolchain(17)
   }

   dependencies {
       testImplementation(libs.futured.lint.konsistRules)
       testImplementation(platform(libs.junit.bom))
       testImplementation(libs.junit.jupiter)
       testRuntimeOnly(libs.junit.platform.launcher)
   }

   tasks.test {
       useJUnitPlatform()
       // Konsist holds the whole codebase in memory, which outgrows the 512 MB default in a large project.
       maxHeapSize = "1g"
       // Konsist reads the source files of the other modules. Declare them, or the test stays UP-TO-DATE after they change.
       inputs.files(
           fileTree(rootDir) {
               include("**/*.kt", "**/*.kts")
               exclude("**/build/**", "**/.gradle/**")
           },
       ).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("konsistSources")
       testLogging {
           events("failed")
           exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
       }
   }
   ```

   `kotlin("jvm")` has no version when the Kotlin Gradle plugin is already on the build classpath, as in a project with convention plugins.
   Otherwise give it the project's Kotlin version.
   `exceptionFormat = FULL` prints the whole Konsist message, with every declaration that breaks the rule, in the build output.

3. Add the test class, `konsistTest/src/test/kotlin/<package>/ArchitectureTest.kt`:

   ```kotlin
   class ArchitectureTest : FuturedArchitectureTests()
   ```

4. Run it with the other lint tools. In a project with the template's `lintCheck` task, add to the root `build.gradle.kts`:

   ```kotlin
   tasks.named("lintCheck") {
       dependsOn(":konsistTest:test")
   }
   ```

   `./gradlew lintCheck` and the CI that runs it then run Konsist too.
   On its own, it runs with `./gradlew :konsistTest:test`, and `./gradlew check` runs it as well.

A failed rule fails the test.
The message names the rule id, says how to fix it and lists each declaration that breaks it, with its file and line:

```text
ArchitectureTest > screen-has-component FAILED
    KoAssertionFailedException: Assert 'screen-has-component' was violated (1 time).
    Add a class named *Component in the same package that implements the Screen interface, or move the interface next to the Component that implements it.
    Invalid declarations:
    └── Interface FirstScreen file:///…/app/src/main/kotlin/app/futured/sample/ui/first/FirstScreen.kt:3:1
```

The test class inherits every Futured rule, so a new rule reaches the project with the next version bump:

| Rule id | Checks |
| --- | --- |
| `screen-has-component` | Every `*Screen` interface in a `ui` package is implemented by a `*Component` class in the same package, as in the KMP template |

### 4. SwiftLint

`iosApp/.swiftlint.yml` loads the team config from Maven Central, with the version in the URL.
`swiftlint-config` is published from version `0.2.0` on:

```yaml
parent_config: https://repo1.maven.org/maven2/app/futured/lint/swiftlint-config/0.2.0/swiftlint-config-0.2.0.yml
# Every warning fails the build. SwiftLint ignores this key in a parent config, so it lives here.
strict: true

# Project settings. Keys below override the Futured config.
```

The version must be the plugin version: `futuredLintSync` writes it and `futuredLintCheck` fails while it differs.
A published version never changes, so a project gets new rules only when it bumps the plugin.

The team config is tested with SwiftLint 0.65.1, the version this repository's CI runs.
The project runs the SwiftLint each developer has from Homebrew, and another version can report differently:
a fixed rule can find new problems in unchanged code, or make a `swiftlint:disable` superfluous, which `strict: true` turns into an error.
When your result differs from a colleague's or from CI, compare `swiftlint version` first.

SwiftLint downloads the file on the first run and caches it in `iosApp/.swiftlint/RemoteConfigCache`, which it adds to `.gitignore` by itself.
When a later download fails, it uses the cache and prints a warning.
Without network and without a cache, or with a version that does not exist, it falls back to its default config and drops `strict: true`, so the run passes.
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

## Override the team config

Each tool has one project file for overrides. Never change the team part itself.

1. Write the reason next to each override.
2. Override as little as possible: one place in the code before one path, and one path before the whole project.
3. Treat an override as temporary: remove it once the code follows the rule.
   When a change makes sense for every project, make it in this repository instead.
4. For old findings, use a baseline instead, see [Adopt it in an existing project](#adopt-it-in-an-existing-project).
   A baseline keeps the rule on for new code, an override turns it off everywhere.

The build does not check overrides in the project files, so review each one in the pull request.
A coding agent can switch a rule off to make its build pass, too.
In the code the build checks that a suppression has a reason, see [Suppressions and TODOs in the code](#suppressions-and-todos-in-the-code).

| Tool | Project file | One place in the code, with `// reason: …` on the line above |
| --- | --- | --- |
| ktlint | `.editorconfig`, below the team block | `@Suppress("ktlint:standard:max-line-length")` |
| detekt | `config/lint-overrides.yml` | `@Suppress("MagicNumber")` |
| Konsist | `ArchitectureTest` | `@Suppress("konsist.screen-has-component")` |
| SwiftLint | `iosApp/.swiftlint.yml`, below `strict: true` | `// swiftlint:disable:next force_unwrapping` |

### Suppressions and TODOs in the code

A suppression in the code says why: `// reason: …` on the line directly above it, or at the end of its line.
A TODO or FIXME names its Jira ticket: `TODO(KMP-123): …`.
Without a ticket, create one before you merge, or fix the code now and delete the comment.
A reason is for code that stays as it is; a TODO is for code that changes later.

```kotlin
// reason: HTTP status codes come from the API as plain ints
@Suppress("MagicNumber")
fun isRedirect(code: Int) = code in 300..399

// TODO(KMP-123): drop the mapper once the API returns enums
```

```swift
// reason: hosts is a constant with one item
// swiftlint:disable:next force_unwrapping
let host = hosts.first!
```

| Tool | Checks | Rule |
| --- | --- | --- |
| detekt | Every `@Suppress` and `@SuppressWarnings` has a reason, for detekt, ktlint, Konsist and the compiler alike | `futured` › `SuppressWithReason` |
| detekt | Every TODO and FIXME in a comment has its ticket | `style` › `ForbiddenComment` in the team config |
| SwiftLint | Every `swiftlint:disable` has a reason | `futured_disable_with_reason` |
| SwiftLint | Every TODO and FIXME in a comment has its ticket | `futured_todo_with_ticket`, which replaces SwiftLint's `todo` |

The ticket is the Jira key in capitals, a dash and the number, followed by a colon.
The build checks the form only: it can't tell whether the ticket exists or the reason is good, so review both in the pull request.
The words TODO and FIXME in capitals count anywhere in a comment, so write "to-do" in prose.

### ktlint

Add sections below the team block.
For ktlint the later section wins, so they override only the properties they set.
Android Studio reads the same file, so it formats the same way.

```ini
# <<< futured-lint <<<

[*.{kt,kts}]
# reason: long URL constants in the API module
max_line_length = 160

[**/legacy/**]
# reason: old module, rewritten in PROJ-456
ktlint = disabled
```

### detekt

detekt reads `config/lint-overrides.yml` after the team config, and its keys win one by one.
Write only what changes; the other settings of the rule stay as the team set them.
A list, such as `excludes`, replaces the team's list, so copy the items you want to keep.

```yaml
complexity:
  LongMethod:
    # reason: the API mappers are long by design.
    excludes: ['**/api/mapping/**']
style:
  MagicNumber:
    active: false # reason: legacy screens, fixed module by module
```

### Konsist

The rules are test methods of `FuturedArchitectureTests`, so a project overrides them in Kotlin:

```kotlin
class ArchitectureTest : FuturedArchitectureTests() {

    // Narrow the code every Futured test checks.
    override val scope: KoScope
        get() = Konsist.scopeFromProject().slice { !it.path.contains("/legacy/") }

    // Switch one test off.
    @Test
    @Disabled("reason: …")
    override fun screenHasComponent() = Unit

    // Add a rule only this project has.
    @Test
    fun `use cases end with UseCase`() { /* … */ }
}
```

An overridden test needs both `@Test` and `@Disabled`. Without `@Test` JUnit drops the test silently.

### SwiftLint

Keys below `strict: true` win over the team config.
`parent_config` and `strict: true` must stay, `futuredLintCheck` fails without them.

```yaml
disabled_rules:
  - conditional_returns_on_newline # reason: legacy screens, fixed module by module

type_name:
  # reason: generated API models use one-letter names.
  min_length: 1
  max_length: 50
```

A rule block replaces the team block for that rule, it does not merge with it.
Copy every key of the team block you want to keep: above, leaving out `max_length` would drop the team's 50 for SwiftLint's default 40.

## Adopt it in an existing project

A coding agent can do the whole move, from the survey to the pull request, with [docs/adopt.md](docs/adopt.md).

An existing project will have findings on day one. Accept the existing ones and fail only on new ones:

1. ktlint: run `./gradlew ktlintFormat` once, in its own pull request, and fix by hand what it cannot.
   Formatting needs no baseline.
2. detekt: run `./gradlew detektBaseline`.
   It writes `config/detekt-baseline/<module>.xml` for each module, for example `shared-ui.xml` for `:shared:ui`.
   Commit the files. From then on, findings listed there are ignored and any new finding fails the build.
3. SwiftLint 0.55 or newer: run `swiftlint lint --write-baseline swiftlint-baseline.json` once in `iosApp`, commit the file,
   and run `swiftlint lint --baseline swiftlint-baseline.json` in the Xcode build phase and in CI.
4. Konsist has no baseline. Fix the findings, or narrow `scope` or switch the test off, see [Konsist overrides](#konsist).

TODOs without a ticket and suppressions without a reason are findings too, so the baselines take the existing ones.

A baseline may only shrink: fix the findings in it over time, and never regenerate it to make a new finding pass.

## Update to a new version

1. Bump `futuredLint` in `gradle/libs.versions.toml`. This updates the plugin, detekt, ktlint and every rule.
2. Run `./gradlew futuredLintSync`. It updates the team block in `.editorconfig` and the version in the SwiftLint URL.
3. Commit everything in one pull request. Until step 2 runs, `futuredLintCheck` fails the build.

## Develop

| Path | Published as | What it is |
| --- | --- | --- |
| `gradle-plugin/` | plugin `app.futured.lint` (`app.futured.lint:gradle-plugin`) | Applies ktlint and detekt with the rules and the team config, and pins their versions |
| `ktlint-rules/` | `app.futured.lint:ktlint-rules` | ktlint rule set `futured` |
| `detekt-rules/` | `app.futured.lint:detekt-rules` | detekt rule set `futured`, enabled by its bundled `config/config.yml` |
| `detekt-config/detekt.yml` | `app.futured.lint:detekt-config@yml` | Team detekt config, which the plugin loads |
| `konsist-rules/` | `app.futured.lint:konsist-rules` | `FuturedArchitectureTests` base class |
| `config/.editorconfig` | inside the plugin, written by `./gradlew futuredLintSync` | Team ktlint config |
| `swiftlint-config/swiftlint.yml` | `app.futured.lint:swiftlint-config@yml` | Team SwiftLint config with the `futured_*` custom rules |
| `sample/` | not published | A consuming project used by `scripts/verify.sh` |

Run the checks with:

```sh
scripts/verify.sh
```

The script needs JDK 17 and `swiftlint` on `PATH`, and takes about 1 minute.
CI pins SwiftLint in `.github/actions/setup-swiftlint/action.yml`, because a new SwiftLint can report differently.
The script warns when the `swiftlint` on your `PATH` is another version.
To move CI to a new SwiftLint, change the version and the checksum there, the `digest` of `portable_swiftlint.zip` in the release,
and the tested version in [SwiftLint](#4-swiftlint).
It builds and tests the rules and the plugin, publishes them to Maven Local and runs `futuredLintSync` in `sample/`.
It also checks that `swiftlint-config` lands at the Maven path the `parent_config` URL names.
`sample/iosApp/.swiftlint.yml` loads the team SwiftLint config straight from `swiftlint-config/`, so the run tests the current version.
Then it proves three things in `sample/`:

1. The clean sample passes all four tools.
2. ktlint fails when `SECRET_LINT_TRIGGERING_WORD` appears in a class name, a string or a comment.
   The word comes from the ktlint test rule `futured:no-secret-trigger-word`. The other tools have real rules, so they need none.
3. One finding of each kind fails its tool:
   an ordinary finding, a `UseCaseShape` finding, a TODO without its ticket and a suppression without its reason fail detekt;
   a warning, a TODO without its ticket and a `swiftlint:disable` without its reason fail SwiftLint;
   and a `*Screen` without its `*Component` fails Konsist.

To try it by hand, put the word anywhere in `sample/` and run `./gradlew -p sample check`, or add a bare TODO to `sample/iosApp` and run `swiftlint lint` there.

## Add a rule

### Pick the tool

ktlint is for formatting only.
For any other Kotlin rule, ask whether one file is enough to decide it:

- **Yes: detekt.** A detekt rule looks at one file at a time.
  The plugin runs it in every module without extra setup, the IDE plugin can show its findings in the editor, and a baseline can hold old findings.
- **No: Konsist.** A Konsist rule sees every file of the project at once, so it can check that something exists, or is missing, in another file.
  In return each project needs the test module from [Konsist](#3-konsist), the CI must run it, and there is no baseline.

| The rule checks | Tool | Example |
| --- | --- | --- |
| Names, shape or calls inside one declaration | detekt | `UseCaseShape`: a use case's name, its `var`s and its public functions |
| The imports of one file | detekt | `domain` must not import `data` |
| That a matching declaration exists in another file | Konsist | `screen-has-component`: `FirstScreen` needs a `FirstComponent` in the same package |
| Something across all files | Konsist | No two classes share a name, every use case has a test class |

detekt with type resolution can follow a reference into another file, but it cannot list the files of the project, so it cannot report that something is missing.

### Where the rule goes

Each tool has one place for its rules:

| Tool | Write the rule | Register it | Test it |
| --- | --- | --- | --- |
| detekt | A `Rule` class in `detekt-rules/src/main/kotlin/app/futured/lint/detekt/` | `FuturedRuleSetProvider`, and `active: true` with its options in `detekt-rules/src/main/resources/config/config.yml` | `dev.detekt.test.lint` in `detekt-rules/src/test/` |
| ktlint | A `Rule` class with the id `futured:<rule>` in `ktlint-rules/src/main/kotlin/app/futured/lint/ktlint/` | `FuturedRuleSetProvider` | `assertThatRule` from `ktlint-test` in `ktlint-rules/src/test/` |
| Konsist | A function in `FuturedKonsistRules` that asserts with `testName` set to the rule id | An `open` test method in `FuturedArchitectureTests` | A test that runs the function on files in a temporary directory, in `konsist-rules/src/test/` |
| SwiftLint | A regex rule `futured_<rule>` under `custom_rules` in `swiftlint-config/swiftlint.yml` | Nothing else | `scripts/verify.sh` |

1. Write the message for the person or the agent who only reads the build output: what is wrong, why it matters and how to fix it.
2. Test both sides: code the rule reports and code it must leave alone.
3. Give every option a team default and show the override in [Override the team config](#override-the-team-config) when a project is likely to need it.
4. Add the rule to the tables in this README.
5. Run `scripts/verify.sh`.

`scripts/verify.sh` does not grow with every rule.
It proves the wiring: that a consuming project runs each tool with the team config and that a Futured rule loads and fails the build.
One rule per tool is enough for that, so a new rule needs only its unit test.
Change the script only when a tool gets its first real rule, which replaces the test rule there, or when the wiring changes.

## Change the team config

The team config is `detekt-config/detekt.yml`, `config/.editorconfig` and `swiftlint-config/swiftlint.yml`.
Change it like code:

1. Open a pull request here.
   Write `# reason:` next to every key that differs from the tool's default, so the next person knows why it is there.
2. A release ships the change.
   Say in the release notes which rule got stricter or looser.
3. Each project takes the change when it moves to that version, see [Update to a new version](#update-to-a-new-version).
   A stricter rule can fail its build: fix the findings, or record them in the baseline.

## Release

1. Merge to `main` through a pull request; the `verify` check must pass.
2. Push a tag `vX.Y.Z` with a strict semantic version, for example `v0.2.0`.
   Only repository admins can create, move or delete tags.
3. `.github/workflows/release.yml` runs `scripts/verify.sh`, signs the artifacts and publishes version `X.Y.Z` of the rules, the team configs and the plugin to Maven Central.
4. It then creates a GitHub Release with generated notes.
5. Open a pull request that moves the README examples to `X.Y.Z`, and `gradle.properties` and `sample/gradle/libs.versions.toml` to the next `-SNAPSHOT`.

The workflow needs these repository secrets: `MAVEN_CENTRAL_REPOSITORY_USERNAME`, `MAVEN_CENTRAL_REPOSITORY_PASSWORD`, `GPG_SIGNING_PRIVATE_KEY` and `GPG_SIGNING_PASSWORD`.
Maven Central never lets you change or delete a published version; to fix a release, push a new patch tag.
Local builds use `0.3.0-SNAPSHOT` from `gradle.properties`.

## Not done yet

- A check that a detekt baseline only shrinks.
- More real rules. detekt, Konsist and SwiftLint have the first ones; the ktlint test rule shows where a ktlint rule goes.

## License

[MIT](LICENSE)
