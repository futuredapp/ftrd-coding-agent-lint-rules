# Rules

What the Futured lint setup checks, by tool.
How to switch a rule off in one project is in [Override the team config](../README.md#override-the-team-config).
How to add a rule is in [CONTRIBUTING.md](../CONTRIBUTING.md#add-a-rule).

A new rule reaches a project with its next version bump.

## The tools' own rules

Each tool runs its own rules with the team config. The config is the source of truth for which rules are on and how they are set:

| Tool | Team config |
| --- | --- |
| detekt | [`detekt-config/detekt.yml`](../detekt-config/detekt.yml), only the changes on top of detekt's default config |
| ktlint | [`config/.editorconfig`](../config/.editorconfig), on top of the ktlint `standard` rule set |
| SwiftLint | [`swiftlint-config/swiftlint.yml`](../swiftlint-config/swiftlint.yml) |

Konsist has no rules of its own; every Konsist rule here is a Futured one.

## Futured rules

### detekt

| Rule | Checks |
| --- | --- |
| [`UseCaseShape`](../detekt-rules/src/main/kotlin/app/futured/lint/detekt/UseCaseShape.kt) | A class whose supertype is `UseCase` or `FlowUseCase` ends with `UseCase`, holds no `var` and has no public function besides its overrides |
| [`SuppressWithReason`](../detekt-rules/src/main/kotlin/app/futured/lint/detekt/SuppressWithReason.kt) | Every `@Suppress` has a reason, see [Suppressions and TODOs in the code](../README.md#suppressions-and-todos-in-the-code) |
| [`DecisionComplexMethod`](../detekt-rules/src/main/kotlin/app/futured/lint/detekt/DecisionComplexMethod.kt) | A function has a complexity of at most 14, see [detekt overrides](../README.md#detekt) to change the limit. It replaces detekt's `CyclomaticComplexMethod`, which is off: a `when` table with plain arms costs 1, not 1 per arm, and `?: return` guards, jumps and plain scope functions are free. The KDoc lists every counted point |
| `ForbiddenComment`, set in the team config | Every TODO and FIXME names its Jira ticket |

### Konsist

| Rule | Checks |
| --- | --- |
| [`screen-has-component`](../konsist-rules/src/main/kotlin/app/futured/lint/konsist/FuturedKonsistRules.kt) | Every `*Screen` interface in a `ui` package is implemented by a `*Component` class in the same package, as in the KMP template |

### SwiftLint

| Rule | Checks |
| --- | --- |
| `futured_disable_with_reason` | Every `swiftlint:disable` has a reason |
| `futured_todo_with_ticket` | Every TODO and FIXME names its Jira ticket |

Both are regex rules under `custom_rules` in [`swiftlint-config/swiftlint.yml`](../swiftlint-config/swiftlint.yml).

### ktlint

No Futured rule yet.
