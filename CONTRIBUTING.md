# Contributing

How to develop the Futured rules, the plugin and the team configs. Using them in a project is in the [README](README.md).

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
and the tested version in [SwiftLint](README.md#4-swiftlint).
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

Last, it checks that SwiftLint still prints `Falling back to default configuration` when it can't load the team config,
because the [Run Script](README.md#4-swiftlint) fails the build on that message.

To try it by hand, put the word anywhere in `sample/` and run `./gradlew -p sample check`, or add a bare TODO to `sample/iosApp` and run `swiftlint lint` there.

## Propose a rule

A rule needs the team's agreement; without it, it isn't a rule.

1. Open a draft pull request with the rule, its tests and its row in [docs/rules.md](docs/rules.md), see [Add a rule](#add-a-rule).
2. Try it on a real project with a `-SNAPSHOT`, see [Release](#release).
   Write in the pull request how many findings it reports there, with one example.
3. Ask the team in Slack. Link the pull request in the vote and the vote in the pull request.
4. Merge when the vote agrees; otherwise close the pull request.

A coding agent does steps 1 and 2 with the [`add-rule`](.claude/skills/add-rule/SKILL.md) skill and saves the vote as a draft in `#kmp`; you review it and send it.

## Add a rule

### Pick the tool

ktlint is for formatting only.
For any other Kotlin rule, ask whether one file is enough to decide it:

- **Yes: detekt.** A detekt rule looks at one file at a time.
  The plugin runs it in every module without extra setup, the IDE plugin can show its findings in the editor, and a baseline can hold old findings.
- **No: Konsist.** A Konsist rule sees every file of the project at once, so it can check that something exists, or is missing, in another file.
  In return each project needs the test module from [Konsist](README.md#3-konsist), the CI must run it, and there is no baseline.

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
3. Give every option a team default and show the override in [Override the team config](README.md#override-the-team-config) when a project is likely to need it.
4. Add the rule to [docs/rules.md](docs/rules.md).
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
3. Each project takes the change when it moves to that version, see [Update to a new version](README.md#update-to-a-new-version).
   A stricter rule can fail its build: fix the findings, or record them in the baseline.

## Release

1. Merge to `main` through a pull request; the `verify` check must pass.
2. Push a tag `vX.Y.Z` with a strict semantic version, for example `v0.2.0`.
   Only repository admins can create, move or delete tags.
   Pick the version by what the release brings, while the version starts with `0.`:
   a new tool, such as Android Lint, raises the middle one (`0.3.1` → `0.4.0`),
   anything else, such as new rules, team config changes or a new task like `lintFormat`, raises the last number (`0.3.0` → `0.3.1`).
3. `.github/workflows/release.yml` runs `scripts/verify.sh`, signs the artifacts and publishes version `X.Y.Z` of the rules, the team configs and the plugin to Maven Central.
4. It then creates a GitHub Release with generated notes.
   Add to them what the version checks more and what a project must change when it updates, because the README's update steps point there.
5. Open a pull request that moves the README examples to `X.Y.Z`, and `gradle.properties` and `sample/gradle/libs.versions.toml` to the next `-SNAPSHOT`.

The workflow needs these repository secrets: `MAVEN_CENTRAL_REPOSITORY_USERNAME`, `MAVEN_CENTRAL_REPOSITORY_PASSWORD`, `GPG_SIGNING_PRIVATE_KEY` and `GPG_SIGNING_PASSWORD`.
Maven Central never lets you change or delete a published version; to fix a release, push a new patch tag.
Local builds use `0.4.1-SNAPSHOT` from `gradle.properties`.
To try one in a project, run `./gradlew publishToMavenLocal` and add `mavenLocal()` to the project's plugin and dependency repositories.
A `-SNAPSHOT` plugin accepts any SwiftLint `parent_config`, and `futuredLintSync` writes the `-SNAPSHOT` version into the URL, which Maven Central doesn't have: keep the released URL.

## Not done yet

- A check that a detekt baseline only shrinks.
- More real rules. detekt, Konsist and SwiftLint have the first ones; the ktlint test rule shows where a ktlint rule goes.
