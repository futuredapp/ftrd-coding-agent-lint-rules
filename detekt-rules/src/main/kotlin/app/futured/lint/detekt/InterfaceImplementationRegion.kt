package app.futured.lint.detekt

import app.futured.lint.detekt.layout.ClassContracts
import app.futured.lint.detekt.layout.SingleInterfaceUseCase
import app.futured.lint.detekt.layout.UseCaseContracts
import app.futured.lint.detekt.layout.parseRegions
import dev.detekt.api.Config
import dev.detekt.api.Configuration
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Location
import dev.detekt.api.Rule
import dev.detekt.api.config
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtClassBody
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtEnumEntry
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.psiUtil.parentsWithSelf

/**
 * A class or named object puts the functions it implements into one named region for each interface in its header:
 *
 * ```kotlin
 * class ExampleComponent : ExampleScreen.Actions, ExampleScreen.SuspendActions {
 *     fun start() = Unit
 *
 *     // region ExampleScreen.Actions
 *     override fun onSearch(query: String) = search(query.trim())
 *     private fun search(query: String) = Unit
 *     // endregion
 *
 *     // region ExampleScreen.SuspendActions
 *     override suspend fun refresh() = Unit
 *     // endregion
 * }
 * ```
 *
 * - The region has the resolved name of the interface with its enclosing types, without the package and type arguments.
 *   The full name works too, and is needed where the class implements two interfaces with the same short name.
 * - The regions stand directly in the class body, in the order of the header.
 *   [ClassMemberOrder] checks their place against the other members.
 * - A region holds the overrides that the interface declares, itself or through its parents, and private helpers.
 *   A function that several interfaces declare belongs to the first of them in the header.
 * - Overrides follow the order of the interface when detekt can read its source.
 *   Two functions have an order when the same interface declares both, so one of a parent has none against one of the child.
 * - Named feature groups may stand inside the region, one level deep. A group stands at the place of its first override.
 *
 * An interface needs no region when the class overrides none of its functions, or only functions that belong to an earlier interface.
 * So one with only properties, inherited defaults or a delegate needs none. Property overrides and `init` blocks never have to move.
 * An override that only a superclass declares belongs to the functions of its visibility.
 *
 * The one exception is a class whose only interface is a use case contract, see [SingleInterfaceUseCase]. It needs no region.
 * When a region has the name of the contract, the rule checks the class as usual.
 *
 * Three switches turn a check off. All are on by default:
 * - `requireRegions`: each implemented interface has a region. Without it, an interface with no region gives no finding.
 *   Its overrides may stand anywhere but in the region of another interface.
 * - `checkFunctionOrder`: the overrides follow the order of the interface.
 * - `checkRegionOrder`: the regions follow the order of the header.
 *
 * The name of a region, what it holds, a second region of one interface and the nesting are always checked.
 * Without `requireRegions` a region with a feature name may hold the only implementation of an interface,
 * but a region with the name of an interface still has to hold functions of it.
 *
 * All fixes of one report fit together, in any order: see [InterfacePlan].
 * This rule and [ClassMemberOrder] do not know each other's fixes. When both report one class, apply the fixes of this rule first
 * and run detekt again, until this rule has no finding there. Only then apply those of [ClassMemberOrder].
 *
 * Without type resolution, in code that only iOS compiles, the rule still checks the regions of an interface that does not resolve:
 * their order, nesting, duplicates, and functions without `override` in them. detekt has no way to report the rest as unchecked
 * without a finding, so these gaps stand here and in `docs/rules.md`.
 *
 * Known gaps, where the rule stays silent:
 * - An override whose owner is unknown, because a type in the header does not resolve and may declare it.
 * - Two interfaces that no region name tells apart, such as `Listener` without a package and `one.Listener`.
 * - Functions that a missing or unnamed marker makes unclear. [ClassMemberOrder] reports the marker.
 * - The order of overrides when the interface comes from another module.
 * - Whether a private helper belongs to its region.
 * - A region with the name of an interface that holds only properties, types or private helpers.
 * - Interfaces, expect declarations, enum entries, local classes, anonymous objects and scripts. An actual class is checked.
 * - A class that implements a function type, `() -> Unit`, needs a region with the name of the type behind it, `Function0`.
 */
class InterfaceImplementationRegion(
    config: Config = Config.empty,
) : Rule(config, DESCRIPTION) {

    @Configuration("whether each interface with an override needs a region")
    private val requireRegions: Boolean by config(true)

    @Configuration("whether the functions in the region of an interface follow the order of that interface")
    private val checkFunctionOrder: Boolean by config(true)

    @Configuration("whether the regions of the interfaces follow the order of the class header")
    private val checkRegionOrder: Boolean by config(true)

    private val switches by lazy(LazyThreadSafetyMode.NONE) {
        InterfaceRegionSwitches(requireRegions, checkFunctionOrder, checkRegionOrder)
    }

    private val useCases by lazy(LazyThreadSafetyMode.NONE) { UseCaseContracts.from(config) }

    override fun visitKtFile(file: KtFile) {
        if (!file.isScript()) file.declarations.filterIsInstance<KtClassOrObject>().forEach { check(it) }
    }

    private fun check(klass: KtClassOrObject) {
        if (klass.hasModifier(KtTokens.EXPECT_KEYWORD)) return
        val body = klass.body ?: return
        // Most classes have no supertype, and then there is nothing to resolve.
        if (klass.superTypeListEntries.isNotEmpty() && (klass as? KtClass)?.isInterface() != true) checkRegions(klass, body)
        body.declarations.filterIsInstance<KtClassOrObject>().filter { it !is KtEnumEntry }.forEach { check(it) }
    }

    private fun checkRegions(klass: KtClassOrObject, body: KtClassBody) {
        val contracts = ClassContracts.of(klass)
        val groups = InterfaceGroups(body, contracts, parseRegions(body), switches)
        if (contracts.mayBeSingleInterfaceUseCase() && !groups.hasRegionNamedAfterInterface()) return

        val identities = mutableMapOf<String, Int>()
        InterfaceRegionProblems(klass, body, groups).all().sortedBy { it.location.textRange.startOffset }.forEach { problem ->
            // Without the number, a baseline entry for one of two equal feature groups would hide the other.
            val number = identities.merge(problem.identity, 1, Int::plus) ?: 1
            val signature = "${klass.path()}$${problem.identity}" + if (number > 1) " #$number" else ""
            report(Finding(Entity(signature, Location.from(problem.location), problem.element), problem.message))
        }
    }

    /** Also when another entry of the header may be a superclass or a second interface, because then nobody knows. */
    private fun ClassContracts.mayBeSingleInterfaceUseCase(): Boolean = SingleInterfaceUseCase.appliesTo(this, useCases) ||
        (!isComplete && interfaces.singleOrNull()?.qualifiedName?.let(useCases::matches) == true)

    /** With the package, because a baseline knows a file by its name only, and two packages can hold equal files. */
    private fun KtClassOrObject.path(): String {
        val classes = parentsWithSelf.filterIsInstance<KtClassOrObject>().toList().asReversed().map { it.name.orEmpty() }
        val packageName = containingKtFile.packageFqName
        return (if (packageName.isRoot) classes else listOf(packageName.asString()) + classes).joinToString(".")
    }

    companion object {
        const val DESCRIPTION = "The implementation of each interface of a class stands in one region with the name of that interface."
    }
}
