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
| [`ReturnCount`](../detekt-rules/src/main/kotlin/app/futured/lint/detekt/ReturnCount.kt) | A function has at most 2 `return`s. A `?: return` and an `if` without `else` that ends in a `return` don't count when they are directly in the function body or directly in a loop there. Labelled returns inside a lambda don't count either. A changed copy of detekt's `style` › `ReturnCount`, which the team config switches off |
| [`DecisionComplexMethod`](../detekt-rules/src/main/kotlin/app/futured/lint/detekt/DecisionComplexMethod.kt) | A function has a complexity of at most 14, see [detekt overrides](../README.md#detekt) to change the limit. It replaces detekt's `CyclomaticComplexMethod`, which is off: a `when` table with plain arms costs 1, not 1 per arm, and `?: return` guards, jumps and plain scope functions are free. The KDoc lists every counted point |
| [`ScreenNamePairing`](../detekt-rules/src/main/kotlin/app/futured/lint/detekt/ScreenNamePairing.kt) | The shared component and the Android entry composable carry the feature prefix of their contract: `CheckoutScreen`, `CheckoutComponent`, `CheckoutScreenUi`. It follows the types, so it needs type resolution and skips code only iOS compiles. Only a composable that ends with `ScreenUi` counts as an entry point: `Header(screen: CheckoutScreen)` and `CheckoutView(screen: CheckoutScreen)` can be children and are never reported. A missing component or platform screen never fails, and components that share a contract have free names. It doesn't check Swift: the names of SwiftUI views and their models are up to the review. See [detekt overrides](../README.md#detekt) for other suffixes and aliases, and [its switches](#switches-of-screennamepairing) |
| `ForbiddenComment`, set in the team config | Every TODO and FIXME names its Jira ticket |

#### Switches of `ScreenNamePairing`

Each switch is `true` by default, and `false` in `config/lint-overrides.yml` turns its check off:

| Switch under `futured: ScreenNamePairing:` | Checks |
| --- | --- |
| `checkComponents` | The component has the name of its contract: `CheckoutScreen` and `CheckoutComponent` |
| `checkEntryPoints` | The Android entry composable has the name of its contract: `CheckoutScreen` and `CheckoutScreenUi` |

A declaration whose check is off keeps its name.
The other check counts that name as taken, so it is silent when its fix would need the same name in the same package or class.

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
