---
name: add-rule
description: Turn a lint rule idea into a draft pull request the team can vote on. Use when someone wants to add or propose a lint rule in this repository.
---

# Add a rule

Takes a rule idea to a draft pull request, tried on a real project, with a Slack vote drafted for it.
The process is [Propose a rule](../../../CONTRIBUTING.md#propose-a-rule), and how to write a rule is [Add a rule](../../../CONTRIBUTING.md#add-a-rule).
Read both before step 1; this skill adds only what they leave to the person running it.

## 1. Pin the rule down

Get from the user:

- one snippet the rule reports, and one close snippet it must leave alone;
- a real project, as a local path, where the team already writes code this way. Rules come from code the team writes, and step 5 tries the rule there.

Done when the user has confirmed both snippets and the project.

## 2. Check it isn't covered yet

Look in each place and note what it says:

- [docs/rules.md](../../../docs/rules.md), the Futured rules;
- the team configs: `detekt-config/detekt.yml`, `config/.editorconfig`, `swiftlint-config/swiftlint.yml`;
- the tool's own rules, including the ones the team config leaves off: detekt's default config, ktlint's standard rules, `swiftlint rules`.

When a built-in rule covers the idea, the change is a team config change, see [Change the team config](../../../CONTRIBUTING.md#change-the-team-config): switch the rule on or set its option, with its `# reason:`, and continue from step 4 with that change.

Done when you can name every place above and what it said.

## 3. Pick the tool

Use [Pick the tool](../../../CONTRIBUTING.md#pick-the-tool) and tell the user the tool and the reason in one sentence.

## 4. Write it

Branch from `main` and follow [Where the rule goes](../../../CONTRIBUTING.md#where-the-rule-goes) test-first:
the test with both snippets from step 1 is red before the rule exists.

Done when `scripts/verify.sh` passes.

## 5. Try it on the real project

Note the project's `git status` first; at the end it must look the same.

- detekt, ktlint or Konsist:
  1. Run `./gradlew publishToMavenLocal` here.
  2. In the project's `settings.gradle.kts`, put `mavenLocal { content { includeGroup("app.futured.lint") } }` first in both `pluginManagement` and `dependencyResolutionManagement` repositories, as `sample/settings.gradle.kts` does.
  3. Set the project's Futured lint version to `version` from this repository's `gradle.properties`, and run `./gradlew futuredLintSync`.
  4. Run the tool: `./gradlew detekt`, `./gradlew ktlintCheck` or `./gradlew :konsistTest:test`.
- SwiftLint: point `parent_config` in the project's `.swiftlint.yml` at this repository's `swiftlint-config/swiftlint.yml` as a local path, and run `swiftlint lint` there.

Count the findings with the new rule's id; findings of other rules come from the version change.
Pick one finding that shows the rule well, and write it as a short snippet without client names or file paths.
Then undo every change in the project.

Done when you have the count and the snippet, and the project's `git status` matches the one you noted.

## 6. Open the draft pull request

Open a draft pull request into `main` with:

- what the rule reports and why, with the snippets from step 1;
- the tool and the reason from step 3;
- the result from step 5: the number of findings and the snippet. Name the project only when the user agrees, because this repository is public;
- the line `Vote: <link>`, which the user fills in.

## 7. Draft the vote

Write the vote for the `#kmp` Slack channel, in the language the user talks to you in:

````
🧹 Lint rule: `<rule id>`
<One sentence: what it reports and why.>
PR: <link> · <N> findings in a real project

:one: add the rule
```<kotlin or swift>
<the snippet it reports>
```
:two: leave it out

Vote with emoji
````

When the rule has an option the team may set differently, such as a limit, give one numbered option per value instead of :one:.

The user sends the vote; you only prepare it:

- With a Slack connector, find `#kmp` by name and save the message there as a draft, then give the user the channel link to review and send it.
- Without one, or when Slack refuses the draft (for example, the user already has a draft in `#kmp`), give the user the message in the chat and say why.

The run ends when the user has the draft or the message. When they send the link to the posted vote, put it in the pull request in place of `<link>`.
