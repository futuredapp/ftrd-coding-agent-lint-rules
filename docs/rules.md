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
| [`ClassMemberOrder`](../detekt-rules/src/main/kotlin/app/futured/lint/detekt/ClassMemberOrder.kt) | The members of a class, interface or named object have one order, see [below](#classmemberorder) |
| [`InterfaceImplementationRegion`](../detekt-rules/src/main/kotlin/app/futured/lint/detekt/InterfaceImplementationRegion.kt) | The functions that a class implements stand in one named region for each interface, see [below](#interfaceimplementationregion) |
| [`FileDeclarationOrder`](../detekt-rules/src/main/kotlin/app/futured/lint/detekt/FileDeclarationOrder.kt) | The declarations of a file have one order, and a file with several types is named after its main one, see [below](#filedeclarationorder) |
| `ForbiddenComment`, set in the team config | Every TODO and FIXME names its Jira ticket |

#### `ClassMemberOrder`

The order, where empty sections are skipped and nested types follow it too:

1. Properties and `init` blocks, in the order they have
2. Secondary constructors
3. The type's own public functions
4. The regions with the implementation of its interfaces
5. Internal and protected functions
6. Private functions
7. Nested types, such as `Args`
8. The companion object

A named region may keep private helpers next to their operations, and counts as one block at the position of its first function:

```kotlin
// region Search
fun findByName(query: String) = normalize(query)
private fun normalize(query: String) = query.trim().lowercase()

fun findByCode(code: String) = compact(code)
private fun compact(code: String) = code.replace("-", "")
// endregion
```

- All functions of a region that are not private belong to one section, and the first function is one of them. A region can also hold private helpers only.
- A region hides nothing else: a property, a nested type or a function of another section between its functions is still out of place.
- A region inside a region can group a feature. The outer region keeps the place of all of them, and each one starts with an operation, not with a private helper.
- A region needs a name, at least one declaration and its `// endregion`. A name after `// endregion` must match.
- Overloads with the same receiver type and name stand together, also across the boundary of a region.
  Private overloads in a public region may each stay next to their operation.
  Overloads of another visibility each belong to the section of their visibility, so the rule compares those only when they follow each other.
- A property or `init` block below a function or a secondary constructor is one finding, at that property, however many functions stand above it.
  The fix moves it up together with the late ones above it, so the order in which the class initializes never changes:

  ```kotlin
  class Feed {
      private val items = mutableListOf<String>()
      fun load() = Unit
      fun refresh() = Unit
      val title = "Feed" // The only finding: move `title` up to the other properties.
  }
  ```

- An extension property that only computes stores nothing and works like a function, so it may stand anywhere, also in a region.
  One with a delegate, and a computed property without a receiver, still belong at the top:

  ```kotlin
  class Editor {
      private val state: State = State.Idle
      fun canClose() = !state.isActive

      private val State.isActive: Boolean // No finding.
          get() = this is State.Saving
  }
  ```

- A class whose only interface is a use case contract needs no region. Its `execute`, or `build` in Arkitekt, is the first function.
  The contracts are in `futured` › `useCaseContracts`, see [detekt overrides](../README.md#detekt).
- An override of a superclass function counts by its visibility. `InterfaceImplementationRegion` checks an override of an interface function outside a region of that interface.
- Code that only iOS compiles has no type resolution. There the rule skips overrides whose origin it can't see, and checks the rest.
- Test source sets such as `src/commonTest`, generated code, scripts and the `_template` scaffolds are not checked.
  Only the name of the source set folder marks test code.
  So the rule checks a module that holds only test helpers, such as fakes in the `commonMain` of a `testing` module.
  To skip that module, add its folder to the `excludes` of the rule in `config/lint-overrides.yml`.
  Your list replaces the team's list, so copy the team's items too, see [detekt overrides](../README.md#detekt):

  ```yaml
  futured:
    ClassMemberOrder:
      excludes:
        # The team's items, from detekt-rules/src/main/resources/config/config.yml.
        - '**/src/{test,tests,*Test,*Tests}/**'
        - '**/src/{test,*Test}[A-Z]*/**'
        - '**/build/generated/**'
        - '**/_template/**'
        # reason: the module holds only fakes for tests.
        - '**/testing/src/commonMain/**'
  ```

A project can switch off a part of the order.
The rule then ignores that part: it does not report it, and no fix moves anything because of it.
All switches are on by default:

| Switch in `futured` › `ClassMemberOrder` | What it checks | When it is `false` |
| --- | --- | --- |
| `checkInitialization` | Properties, `init` blocks and secondary constructors stand at the top, with nothing else between them | They may stand anywhere, and no fix moves them, not even with the region around them |
| `checkFunctionOrder` | Public functions, regions of interfaces, internal and protected functions, private functions | Functions and their regions may have any order, but still belong below the properties and above the types |
| `checkTypePlacement` | Nested types, then the companion object, stand at the end | They may stand anywhere, also between two properties |
| `checkOverloads` | Overloads stand together | They may stand apart |
| `checkUseCaseEntryPoint` | `execute`, or `build` in Arkitekt, is the first function of a use case | It counts as an override of an interface outside a region, which this rule does not check |

```yaml
futured:
  ClassMemberOrder:
    # reason: the project groups functions by feature.
    checkFunctionOrder: false
```

- The rule always checks the markers and the content of regions, because a region needs both whatever the order is.
- With `checkFunctionOrder` off, only a function of the same visibility separates two overloads.
  So a private helper may stand between two public overloads.

#### `InterfaceImplementationRegion`

A class or named object puts the functions it implements into one region for each interface in its header.
The regions follow the class's own public functions, in the order of the header:

```kotlin
class ExampleComponent : ExampleScreen.Actions, ExampleScreen.SuspendActions {
    fun start() = Unit

    // region ExampleScreen.Actions
    override fun onSearch(query: String) = search(query.trim())
    private fun search(query: String) = Unit
    // endregion

    // region ExampleScreen.SuspendActions
    override suspend fun refresh() = Unit
    // endregion
}
```

This fails, because nothing says which interface each function implements:

```kotlin
class ExampleComponent : ExampleScreen.Actions, ExampleScreen.SuspendActions {
    override fun onSearch(query: String) = Unit
    override suspend fun refresh() = Unit
}
```

The name:

- The region has the resolved name of the interface with its enclosing types, without the package and type arguments.
- The full name works too. It is needed where the class implements two interfaces with the same short name.

The content:

- A region holds the overrides of its interface, in the order the interface has them, and private helpers.
- Two functions have an order when the same interface declares both.
  When a child interface repeats them in another order than its parent, those two may stand in any order.
  So the functions of a parent keep the order of the parent, and may stand before or after those that only the child declares.
- A function that several interfaces declare belongs to the first of them in the header.
- Named feature groups may stand inside the region, one level deep.
  A group stands at the place of its first override, so a group with the first and the third function may stand before the second.
- An interface region stands directly in the class body, not in a feature region.

What needs no region:

- An interface without an overridden function: only properties, inherited defaults or a delegate.
- An override that only a superclass declares. It counts by its visibility.
- Interfaces and expect declarations. The actual class needs its regions.

**The exception for use cases.**
A class whose only interface is a use case contract needs no region, with or without private helpers:

```kotlin
class SearchUseCase : UseCase<SearchUseCase.Args, List<Result>> {
    override suspend fun execute(args: Args) = load(args.query)
    private fun load(query: String) = emptyList<Result>()

    data class Args(val query: String)
}
```

- `ClassMemberOrder` then wants `execute`, or `build` in Arkitekt, to be the first function.
- A second interface ends the exception, and so does a region with the name of the contract: the rule then checks the class as usual.
- A class name that ends with `UseCase` or a function named `execute` is not enough. This fails:

```kotlin
interface Runner { fun execute() }

class SyncUseCase : Runner {
    override fun execute() = Unit
}
```

- The contracts are in `futured` › `useCaseContracts`, see [detekt overrides](../README.md#detekt).

**Switches.**
A project can turn three checks off in `config/lint-overrides.yml`, each alone or together. All are on by default:

```yaml
futured:
  InterfaceImplementationRegion:
    # reason: the team wants regions only in large classes.
    requireRegions: false
```

| Switch | With `false` |
| --- | --- |
| `requireRegions` | An interface without a region gives no finding, and no fix asks for a new region |
| `checkFunctionOrder` | The functions in the region of an interface may have any order |
| `checkRegionOrder` | The regions of the interfaces may have any order |

The rule always checks the name of a region, what it holds, a second region for one interface and the nesting.
So without `requireRegions`:

- When an interface has a region, all its overrides still belong in it.
- When it has none, its overrides may stand anywhere, also in a region with a feature name, but not in the region of another interface.
  The fix moves such an override out, next to the regions of the interfaces.
  With private helpers directly below it, it goes to the private functions, because `ClassMemberOrder` wants the helpers there.
- A region with the name of an interface has to hold functions of it.

**When `ClassMemberOrder` reports the same class.**
The two rules do not know each other's fixes, so fixes of both at once can clash:

1. Apply the fixes of `InterfaceImplementationRegion`.
2. Run detekt again, and repeat step 1 until this rule reports nothing in the class.
3. Apply the fixes of `ClassMemberOrder` that detekt reports then, and run it again.

What the rule can't check:

- Code that only iOS compiles has no type resolution.
  There the rule skips overrides whose interface it can't see, and still checks the order, nesting and duplicates of the regions.
  detekt can't show such a gap in the report without a finding, so a clean report of `iosMain` does not mean that every region is there.
- The order of overrides, when the interface comes from another module.
- When a region holds the region of an interface next to other functions, `ClassMemberOrder` does not judge those functions.
  Once the inner region has moved out, it can report their place or their order.
- `ClassMemberOrder` reports malformed markers. This rule stays silent about the functions around them.
- Test source sets, generated code, scripts and the `_template` scaffolds are not checked.
  A module that holds only test helpers is checked.
  To skip it, see the note on `excludes` in [`ClassMemberOrder`](#classmemberorder), and write the same `excludes` for this rule too.
#### `FileDeclarationOrder`

The order at the top level of a file, where empty sections are skipped:

1. The main declaration, which the file is named after
2. The implementation, when the main declaration is an interface
3. Related types, such as arguments, results and states
4. Error templates, the types with `@IncludeErrors`
5. Public functions and extensions
6. Internal functions
7. Private functions
8. Compose previews and their providers, whatever their visibility

What is the main declaration:

| The file has | Main declaration |
| --- | --- |
| A type or a composable with the name of the file | That one. `Catalog.kt` starts with `Catalog`, then `DefaultCatalog` |
| One interface and its implementation | The interface, also in a file named `DefaultCatalog.kt`, which the rule reports |
| Only functions with the name of the file, apart from the case of its first letter, and no visible type | All of them together, such as `fun Modifier.autoStatusBar()` in `AutoStatusBar.kt` |
| One regular class, and models that its signatures use | The class, also in a file named `SearchResult.kt`, which the rule reports |
| One use case, and types that its signatures use | The use case |
| Several equal types, or only functions | None. Any descriptive name is fine |

A project can switch four parts off, alone or together, in `config/lint-overrides.yml`. The team value of each is `true`:

```yaml
futured:
  FileDeclarationOrder:
    checkPreviews: false # reason: each preview stands below its composable
```

| Switch | What it checks | With `false` |
| --- | --- | --- |
| `checkFileName` | The file has the name of its main declaration | No finding about the name. The name still helps to find the main declaration |
| `checkFunctionOrder` | Sections 5 to 7: public, internal, private | Functions may have any order, but stay below the main declaration and the types. A function of any visibility between two overloads separates them |
| `checkOverloads` | Overloads stand together | They may stand apart, each in the section of its visibility |
| `checkPreviews` | Section 8: previews, their providers and preview helpers come last | They may stand anywhere, also in a region. When a region moves, they go along. They are still never the main declaration |

The order of the main declaration, its implementation and the types, the region markers and what a region may hold have no switch.

- The rule checks a file name when several types are visible and one is clearly the main one. The other names belong to ktlint's `standard:filename`.
  That rule leaves out one case, so this one reports it: one regular type, and functions that all have it in their signature, such as `class Search` and `fun open(search: Search)` in `Helpers.kt`.
  A file with a model and its mapping functions keeps its descriptive name.
  A platform suffix does not count: `Search.android.kt` fits `Search`.
- A visible composable silences the check of the name.
  A file `SuggestionLift.kt` with `class SuggestionLiftState` and composables that all take it gets no report, because a screen with its state class looks the same.
- A rename is never automatic.
  When the file has public top-level functions or properties, it also changes the Swift entry point, so check the Swift callers first.
  When it has `expect` declarations, its platform files, such as `Search.android.kt` and `Search.ios.kt`, need the same new name.
- Two public types can both look like the main one, such as `UserMapper` and `User` in `User.kt`.
  Then the rule does not say which one comes first.
  An internal type does not compete with a public one that has the name of the file.
- Named regions work as in [`ClassMemberOrder`](#classmemberorder): one may keep private helpers next to their operations, and counts as one block.
  It moves no preview ahead of production code, and no supporting type ahead of its owner.
  A production function between the previews of a region has to leave it.
- A preview helper is an internal or private declaration that only previews use, or other preview helpers, such as `internal object CardPreviewData`.
  For an internal one the rule looks at all files of the compilation, and one production user makes it production code.
  It may stand in its own section or anywhere among the previews.
  Known gap: the rule can't see a user that detekt does not read.
  That is code that only another platform compiles, such as `iosMain` for a common declaration, and generated code.
- Overloads with the same receiver type and name stand together.
- Top-level properties and type aliases may stand anywhere, because moving a property can change the initialization.
- When a type and a composable are both visible and neither has the name of the file, the rule does not say which one comes first.
  The types still stand above the other functions.
- The fixes of one report fit together: apply them in any order, and the file is right.
  "Below `a()` in this order" lists everything that has to stand there.
- Code that only iOS compiles has no type resolution. There the rule skips functions and classes whose annotations or supertypes it can't see, and what may be a preview helper, and checks the rest.
- It skips the same files as [`ClassMemberOrder`](#classmemberorder), and it checks a module that holds only test helpers too.
  The note there says how to skip such a module.
  Each rule has its own `excludes`, so add the folder under `FileDeclarationOrder` as well.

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
