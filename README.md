# ftrd-coding-agent-lint-rules

Shared Futured lint rules and strict team configuration for ktlint, detekt, Konsist and SwiftLint.
Every Futured Kotlin Multiplatform project uses the same rules and the same config, so code written by people and by coding agents is checked the same way.

The artifacts are on Maven Central under the group `app.futured.lint`.

**Status:** early. The team configs are complete and strict, and the first Futured rules are in [docs/rules.md](docs/rules.md); more come next.

## Start here

| You want to | Read |
| --- | --- |
| Lint a new project | [Set up](#set-up) |
| Move an existing project to it | [docs/adopt.md](docs/adopt.md), the steps for a coding agent, or [Adopt it in an existing project](#adopt-it-in-an-existing-project) by hand |
| Update to a new release | [Update to a new version](#update-to-a-new-version) |
| Know which command to run | [Commands](#commands) |
| See which rules it checks | [docs/rules.md](docs/rules.md) |
| Switch a rule off or change it in one project | [Override the team config](#override-the-team-config) |
| Add a rule or change the team config for everyone | [CONTRIBUTING.md](CONTRIBUTING.md) |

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

Each tool runs its own rules with the team config, plus the Futured rules on top.
Both are listed in [docs/rules.md](docs/rules.md). A new rule reaches a project with its next version bump.

## Commands

| Command | What it does | When |
| --- | --- | --- |
| `./gradlew lintFormat` | Formats the Kotlin code with ktlint where it can, then runs `lintCheck` | Before a pull request |
| `./gradlew lintCheck` | ktlint, detekt and Android Lint in every module, and Konsist. Changes no file. A task of the KMP template, not of the plugin | The CI runs it |
| `./gradlew detekt`, `./gradlew ktlintCheck` or `./gradlew :konsistTest:test` | One tool only | While you fix a finding of that tool |
| `./gradlew futuredLintSync` | Writes the team block into `.editorconfig` and the plugin version into the SwiftLint URL | After a version bump. `futuredLintCheck` says when |
| `./gradlew detektBaseline` | Writes the detekt baseline of every module | Once, when an existing project adopts the plugin |
| `swiftlint lint` in `iosApp` | SwiftLint, which Xcode also runs on every build | While you fix a SwiftLint finding |

The plugin's own checks need no command: they run before `detekt`, `ktlintCheck` and `check`, see [How it works](#how-it-works).
`lintFormat` does not stop at what ktlint can't fix: `ktlintCheck` in `lintCheck` reports it.
The CI runs `lintCheck` and not `lintFormat`, because a CI that formats the code would pass a pull request with unformatted code.
A project without the template's `lintCheck` runs `./gradlew lintFormat detekt ktlintCheck :konsistTest:test`; there `lintFormat` only formats.
`-x <task>` leaves one task out of a run, for example `./gradlew lintFormat -x detekt`.

## Set up

For a new project, or by hand. An existing project also reads [Adopt it in an existing project](#adopt-it-in-an-existing-project).

### Requirements

| What | Version | Tested with |
| --- | --- | --- |
| Kotlin | 2.2 or newer | 2.2.21 and 2.4.0 |
| Gradle | 8.14 or newer | 8.14.3 and 9.3.1 |
| JDK that runs Gradle | 17 or newer | 17 |

The plugin pins the lint tools, so the project must not declare its own versions of them:
detekt `2.0.0-alpha.8`, ktlint `1.8.0` through ktlint-gradle `14.2.0`, and the Futured rules at the plugin's version.
It only adds lint tasks and puts nothing on the app's classpath, so the app's own libraries are not affected.

Type resolution loads the Kotlin compiler into the Gradle daemon.
Give it at least `-XX:MaxMetaspaceSize=2g` in `org.gradle.jvmargs`:
with 1g the KMP template's daemon ran out of Metaspace on a clean build.

The examples use version `0.4.0`; pick the latest from the [releases](https://github.com/futuredapp/ftrd-coding-agent-lint-rules/releases).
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
In a project with convention plugins or `buildSrc`, such as the KMP template, apply it in the lint convention plugin:

```toml
# gradle/libs.versions.toml
[versions]
futuredLint = "0.4.0"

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

Without convention plugins, apply it in each module with `id("app.futured.lint") version "0.4.0"`.

The plugin sets up:

- detekt with the `futured` rule set and the team config on top of detekt's default config.
  It checks every `src/<source set>/kotlin` and `src/<source set>/java` folder, so tests, flavors and Kotlin in `src/main/java` too,
  and skips generated code. detekt's default config already leaves tests out of rules such as `MagicNumber`.
  `./gradlew detekt` checks with type resolution wherever detekt can, so rules such as `UnusedImport` and `LongParameterList` run.
  It runs detekt's task for each JVM and Android compilation: `detektMain` and `detektTest` in a JVM module,
  `detektMainAndroid` and `detektHostTestAndroid` in a Kotlin Multiplatform module, and in an Android app the variants of the `debug` build type.
  Kotlin Native has no such task, so code that only iOS compiles, such as `iosMain`, is checked without type resolution.
  Each file is checked once, and one run reports every finding.
- ktlint with the `futured` rule set. It reads its config from `.editorconfig`.
- A detekt baseline per module, when its file exists, see [Adopt it in an existing project](#adopt-it-in-an-existing-project).
- `detektReportMerge` in the root project, which writes `build/reports/detekt/merged.xml`, for example for Danger.
- `futuredLintSync` and `futuredLintCheck` in the root project, see [Team files](#team-files) and [Every lint tool runs](#every-lint-tool-runs).
- `lintFormat` in the root project. It runs ktlint's format work in every module and then `lintCheck`, when the project has it.
  detekt, ktlint's checks, Android Lint and the tests, Konsist included, wait until the formatting is done.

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
   futuredLint = "0.4.0"
   junit5 = "5.13.4"

   [libraries]
   futured-lint-konsistRules = { module = "app.futured.lint:konsist-rules", version.ref = "futuredLint" }
   junit-bom = { module = "org.junit:junit-bom", version.ref = "junit5" }
   junit-jupiter = { module = "org.junit.jupiter:junit-jupiter" }
   junit-platform-launcher = { module = "org.junit.platform:junit-platform-launcher" }
   ```

   The version is `junit5`, because the KMP template already uses `junit` for the version of `androidx.test.ext:junit`.

   `konsist-rules` brings Konsist `1.0.0-beta.1` and the JUnit API with it.
   Its version must be the plugin version, so a version bump can't leave it behind: the plugin fails while it differs.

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
       // Konsist skips hidden folders such as .claude or .worktrees, which can hold worktrees with copies of the code.
       inputs.files(
           fileTree(rootDir) {
               include("**/*.kt", "**/*.kts")
               exclude("**/build/**", "**/.*/**")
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
   The module has no app code, so it doesn't apply `app.futured.lint`.
   A root `allprojects {}` or `subprojects {}` block reaches this module too; when it registers a task the JVM plugin already has, such as `testClasses`, skip `:konsistTest` there.
   `exceptionFormat = FULL` prints the whole Konsist message, with every declaration that breaks the rule, in the build output.

3. Add the test class, `konsistTest/src/test/kotlin/<package>/ArchitectureTest.kt`:

   ```kotlin
   import app.futured.lint.konsist.FuturedArchitectureTests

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

### 4. SwiftLint

`iosApp/.swiftlint.yml` loads the team config from Maven Central, with the version in the URL.
`swiftlint-config` is published from version `0.2.0` on:

```yaml
parent_config: https://repo1.maven.org/maven2/app/futured/lint/swiftlint-config/0.4.0/swiftlint-config-0.4.0.yml
# Every warning fails the build. SwiftLint ignores this key in a parent config, so it lives here.
strict: true

# Project settings. Keys below override the Futured config.
```

The version must be the plugin version: `futuredLintSync` writes it and `futuredLintCheck` fails while it differs.
A published version never changes, so a project gets new rules only when it bumps the plugin.

Run SwiftLint from this Run Script build phase. It runs in Xcode and in CI through `xcodebuild`.
SwiftLint passes everything when it finds no `.swiftlint.yml` or can't load the team config, see [SwiftLint config by URL](#swiftlint-config-by-url), so the script fails in both cases.
Xcode runs it in the folder of the `.xcodeproj`; when `.swiftlint.yml` is in another folder, change the `cd`, for example to `"${SRCROOT}/../.."`.
Keep the first line: `futuredLintCheck` looks for it in the Xcode projects, see [Team files](#team-files).

```sh
# futured-lint: SwiftLint Run Script
if test -d "/opt/homebrew/bin/"; then
  PATH="/opt/homebrew/bin/:${PATH}"
fi
export PATH

if ! which swiftlint >/dev/null; then
  echo "error: SwiftLint not installed, run: brew install swiftlint"
  exit 1
fi

# The folder with .swiftlint.yml. SwiftLint lints this folder and reads its baseline from here.
cd "${SRCROOT}" || exit 1
if [ ! -f .swiftlint.yml ]; then
  echo "error: No .swiftlint.yml in $(pwd). Set the cd in this Run Script to the folder that has it."
  exit 1
fi

baseline=""
if [ -f swiftlint-baseline.json ]; then
  baseline="--baseline swiftlint-baseline.json"
fi

# SwiftLint passes everything with its default config when it cannot load the Futured config.
output="$(swiftlint lint $baseline 2>&1)"
status=$?
echo "$output"
if echo "$output" | grep -q "Falling back to default configuration"; then
  echo "error: SwiftLint could not load the Futured config. Check the parent_config URL in .swiftlint.yml and the network."
  exit 1
fi
exit $status
```

## Adopt it in an existing project

A coding agent can do the whole move, from the survey to the pull request, with [docs/adopt.md](docs/adopt.md).
By hand, follow [Set up](#set-up). A project that had its own lint setup also changes this:

- Remove its detekt and ktlint plugins, their versions and its `detektReportMerge` task.
- In a `lintCheck` task that picks modules by plugin id, as the template's `LintCheckTask` does, change `io.gitlab.arturbosch.detekt` to `dev.detekt`.
  Until then `lintCheck` skips detekt, and the plugin fails it, see [Every lint tool runs](#every-lint-tool-runs).
- Add the Konsist test module and run it from `lintCheck`, see [Konsist](#3-konsist). The plugin fails every lint task while no module runs Konsist.
- Move the changes in `config/detekt.yml` that are stricter than the team config to `config/lint-overrides.yml`, see [Override the team config](#override-the-team-config),
  drop the looser ones, and delete `config/detekt.yml`.
- Run `./gradlew futuredLintSync`, move `iosApp/.swiftlint.yml` to the team config and replace the Xcode Run Script, see [SwiftLint](#4-swiftlint).

The plugin stops the build with the fix while a module still applies detekt 1 (`io.gitlab.arturbosch.detekt`) or while `config/detekt.yml` exists.

An existing project will have findings on day one. Accept the existing ones and fail only on new ones:

1. ktlint: run `./gradlew ktlintFormat` once, in its own commit, and fix by hand what it cannot.
   Formatting needs no baseline.
2. detekt: run `./gradlew detektBaseline`.
   It writes `config/detekt-baseline/<module>.xml` for each module, for example `shared-ui.xml` for `:shared:ui`,
   and next to it one file for each compilation that detekt checks with type resolution, such as `shared-ui-main.xml`.
   A compilation without its own file reads the module file.
   Commit the files. From then on, findings listed there are ignored and a new finding fails the build.
   detekt keys a finding by rule, file name and the place in the code, such as `MagicNumber:Timeout.kt:4242`, not by line:
   moved lines and a renamed function still match, a changed place (`4242` to `4343`) is a new finding.
   The same finding a second time in the same file has the same key, so the baseline hides it too.
3. SwiftLint 0.55 or newer: run `swiftlint lint --write-baseline swiftlint-baseline.json` once in the folder of `.swiftlint.yml` and commit the file.
   The [Run Script](#4-swiftlint) uses it when it exists.
   SwiftLint keys a finding by file, rule and the text of its line: moved lines still match,
   while an edited line or any further finding in the file fails the build.
4. Konsist has no baseline. Fix the findings, or narrow `scope` or switch the test off, see [Konsist overrides](#konsist).

TODOs without a ticket and suppressions without a reason are findings too, so the baselines take the existing ones.

A baseline may only shrink: fix the findings in it over time, and never regenerate it to make a new finding pass.
After a fix, regenerate it, so the fixed finding leaves the file: a stale entry would let the same finding back in unnoticed.
The one exception is the pull request that moves to a new version, see [Update to a new version](#update-to-a-new-version).
The build doesn't check that a baseline only shrinks, so review its diff in the pull request.

## Update to a new version

1. Bump `futuredLint` in `gradle/libs.versions.toml`. This updates the plugin, detekt, ktlint and every rule, the Konsist ones included.
2. Run `./gradlew futuredLintSync`. It updates the team block in `.editorconfig` and the version in the SwiftLint URL.
3. Commit everything in one pull request. Until step 2 runs, `futuredLintCheck` fails the build.
4. A version that checks more, with a new or stricter rule or more source folders, can fail the build on code that was there before.
   Fix the findings, or record them by regenerating the baseline in this pull request, or override the rule with its reason, see [Override the team config](#override-the-team-config).
   This is the only time a baseline may grow. The release notes say what a version checks more.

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

A suppression in the code says why: `// reason: …` on the line directly above it, above the declaration's other annotations such as `@Composable`, or at the end of its line.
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

`ElseCaseInsteadOfExhaustiveWhen` reports `else` in a `when` over an enum or a sealed type, so the compiler can point to every `when` a new case must handle.
Where `else` really means "every other case", such as error codes from the server or a PIN pad's digits, list the type by its fully qualified name:

```yaml
potential-bugs:
  ElseCaseInsteadOfExhaustiveWhen:
    # reason: the app handles a few server error codes and shows a generic message for the rest
    ignoredSubjectTypes: ['com.example.network.ErrorCode']
```

`UseCaseShape` matches the supertype by name, so it needs no type resolution, and it skips use cases that extend a project base class.
A project with another naming scheme sets its suffixes in `config/lint-overrides.yml`:

```yaml
futured:
  UseCaseShape:
    # reason: the project names use cases *Case and *FlowCase
    nameSuffixes: ['UseCase', 'Case']
```

`ScreenNamePairing` compares the component and the Android entry composable of a screen with the contract they use, such as `CheckoutScreen`.
A composable counts as an entry point only when its name ends with one of `entryPointSuffixes`, so `CheckoutView` is never reported by default.
A project with another naming scheme sets its suffixes.
A name that differs on purpose is an alias of one contract, written with the contract's fully qualified name:

```yaml
futured:
  ScreenNamePairing:
    # reason: the project names entry composables *View
    entryPointSuffixes: ['View']
    aliases:
      # reason: the member variant of the checkout is still in development, KMP-123
      - 'com.example.checkout.CheckoutScreen=GuestCheckoutComponent'
```

`ReturnCount` is the Futured copy of detekt's rule, so its settings go under `futured`, not `style`.
It allows early returns in more places than detekt, and counts returns that detekt misses, such as those in a `when` that sets the first `val`.
A setting left under `style` that differs from the team value fails detekt with the place to move it to.
`active: false` there equals the team value, so detekt can't report it: switch the rule off under `futured`.

```yaml
futured:
  ReturnCount:
    max: 3 # reason: the parsers return from a `when` on each kind of token
```

`DecisionComplexMethod` replaces detekt's `CyclomaticComplexMethod`, which the team config switches off.
It allows a complexity of 14 in each function. Its message lists what it counted, and a project can change the limit:

```yaml
futured:
  DecisionComplexMethod:
    # reason: the team agreed on a stricter limit for this project
    allowedComplexity: 12
```

`FileDeclarationOrder` asks to rename a file when another type in it is the main one.
A project whose Swift code calls the functions of such a file can leave that file out until the Swift callers change.
The list replaces the team's list, so copy that one first:

```yaml
futured:
  FileDeclarationOrder:
    excludes:
      - '**/src/{test,tests,*Test,*Tests}/**'
      - '**/src/{test,*Test}[A-Z]*/**'
      - '**/build/generated/**'
      - '**/_template/**'
      - '**/PlatformHelpers.kt' # reason: Swift calls PlatformHelpersKt
```

- Delete an old override of `complexity` › `CyclomaticComplexMethod`, or move its limit here.
  With `active: true` it switches detekt's rule back on, and both rules report the same function.
- A `@Suppress("CyclomaticComplexMethod")` in the code works on the new rule too.
- A baseline entry for `CyclomaticComplexMethod` does not, because a baseline uses the rule's own name.
  Regenerate the baseline when you update, see [Update to a new version](#update-to-a-new-version).

`ClassMemberOrder` knows a use case by its interface, matched by fully qualified name, and wants its `execute` or `build` to be the first function.
The names are in `useCaseContracts`, directly under `futured`, because every rule that needs them reads the same list.
It covers Arkitekt and the `core.usecase` package of the KMP template. `*.` at the start stands for the project's package.
A project with its own contract repeats the list, because it replaces the team's:

```yaml
futured:
  useCaseContracts:
    - '*.core.usecase.UseCase'
    - '*.core.usecase.OutcomeUseCase'
    - '*.core.usecase.FlowUseCase'
    - '*.core.usecase.OutcomeFlowUseCase'
    # reason: the sync module has its own contract
    - 'com.example.sync.SyncUseCase'
```

A simple name such as `UseCase`, or `*.UseCase`, fails detekt, because it also fits unrelated types.

`InterfaceImplementationRegion` reads the same list: a class whose only interface is one of these contracts needs no region for it.
Every other class puts the functions of each interface into a region with its name, see [the rule](docs/rules.md#interfaceimplementationregion).
A project can leave out a folder. The list replaces the team's, so it repeats those items:

```yaml
futured:
  InterfaceImplementationRegion:
    # reason: the legacy screens get their regions when we rewrite them
    excludes: ['**/src/{test,tests,*Test,*Tests}/**', '**/src/{test,*Test}[A-Z]*/**', '**/build/generated/**', '**/_template/**', '**/legacy/**']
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

## How it works

### Team files

Two team files live in the project's repository, because the IDE and Xcode read them from there:
the ktlint block in `.editorconfig` and the SwiftLint config URL in `iosApp/.swiftlint.yml`.
The plugin carries both for its version:

- `./gradlew futuredLintSync` writes the team block into `.editorconfig` between marker lines and the plugin version into the SwiftLint URL.
- `futuredLintCheck` runs before `check`, `detekt` and `ktlintCheck`.
  It fails while the block differs from the plugin's, while the SwiftLint URL has another version,
  while `iosApp/.swiftlint.yml` does not load the team config with `strict: true`,
  or while no Xcode project in the repository has the [Run Script](#4-swiftlint), found by its first line.
  The error says how to fix it.

A project without `iosApp/.swiftlint.yml` has only the `.editorconfig` part.
The plugin looks for `*.xcodeproj` up to three folders below the root, such as `iosApp/App/App.xcodeproj`, and skips build output and `Pods`.
A project whose Xcode project is generated, for example by XcodeGen or Tuist, and not committed, or lies deeper, has no Run Script check.

### Every lint tool runs

A deleted line in `lintCheck`, or an old plugin id in it, would leave the build green with a tool skipped.
So the plugin checks the tasks a build runs before the first one starts:

- Whenever `futuredLintCheck` runs, a module must depend on `konsist-rules`, in the plugin version, see [Konsist](#3-konsist).
- When `lintCheck` runs, it must include `detekt` and `ktlintCheck` of every module with the plugin and `test` of the Konsist module.
- A task left out on purpose with `-x`, as in `./gradlew lintCheck -x detekt`, is not required.
- With `org.gradle.configureondemand=true`, Gradle configures only the modules a build needs, so `./gradlew :shared:ui:detekt` can't see the Konsist module.
  There the Konsist module is required only when `lintCheck` runs.

The error names the skipped tasks and how to add them.
`sample/build.gradle.kts` has a complete `lintCheck`.

### SwiftLint config by URL

The team config is tested with SwiftLint 0.65.1, the version this repository's CI runs.
The project runs the SwiftLint each developer has from Homebrew, and another version can report differently:
a fixed rule can find new problems in unchanged code, or make a `swiftlint:disable` superfluous, which `strict: true` turns into an error.
When your result differs from a colleague's or from CI, compare `swiftlint version` first.

SwiftLint downloads the file on the first run and caches it in `iosApp/.swiftlint/RemoteConfigCache`, which it adds to `.gitignore` by itself.
When a later download fails, it uses the cache and prints a warning.
Without network and without a cache, or with a version that does not exist, it falls back to its default config, prints `Falling back to default configuration` and drops `strict: true`, so the run passes.
It also uses its default config, with no message, when it finds no `.swiftlint.yml` in the folder it runs in.
SwiftLint has no option to fail instead, so the [Run Script](#4-swiftlint) checks both.
## License

[MIT](LICENSE), except for the files copied from [detekt](https://github.com/detekt/detekt), which are under the [Apache License 2.0](detekt-rules/src/main/resources/META-INF/licenses/detekt/LICENSE).
Each of them names its source and what changed in it.
