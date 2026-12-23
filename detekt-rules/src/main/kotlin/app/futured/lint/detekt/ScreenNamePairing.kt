package app.futured.lint.detekt

import dev.detekt.api.Config
import dev.detekt.api.Configuration
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.RequiresAnalysisApi
import dev.detekt.api.Rule
import dev.detekt.api.config
import org.jetbrains.kotlin.analysis.api.KaSession
import org.jetbrains.kotlin.analysis.api.analyze
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction

/**
 * The shared component and the Android entry composable of a screen carry the feature prefix of its contract:
 * `CheckoutScreen`, `CheckoutComponent` and `CheckoutScreenUi`.
 *
 * The types make the relationship and only then the rule compares names.
 * A contract is an interface that ends with one of [contractSuffixes].
 * A component is a class that names the contract as its supertype, an entry point is a composable that takes the contract as a parameter.
 * Contracts are told apart by their qualified names.
 *
 * It reports only what the compilation proves, and is silent in every other case:
 * - A missing component, entry point or platform is never a finding. Konsist's `screen-has-component` covers the missing component.
 * - A component is reported only when it is the single implementation of its contract. Components that share a contract have free names.
 *   Another class, object, sub-interface or type alias of the contract counts as another implementation, a test double does not.
 * - A component is compared only with a contract in the same module and source set, because another one can hold a second implementation.
 * - An entry point is reported only when no composable has the right name and no other composable may be the entry point.
 *   Previews, test doubles, private composables, scaffolds with a composable slot, composables that return a value
 *   and hosts that take several screens are not entry points.
 *   A receiver, a nullable contract or a required parameter that is no callback may mark a child, so they silence the rule.
 * - An interface that is sealed, or that an object, an enum or a data class implements, lists destinations and is no contract.
 *
 * Known gaps:
 * - It sees one compilation. A second component in another module or in `iosMain` is invisible to it,
 *   and so is the entry point when a module holds only a public child composable. List such a name in [aliases].
 * - The rule needs type resolution, so detekt skips it in code that only iOS compiles, such as `iosMain`.
 * - It doesn't check Swift: the names of SwiftUI views and their models are up to the review.
 */
class ScreenNamePairing(
    config: Config = Config.empty,
) : Rule(config, DESCRIPTION),
    RequiresAnalysisApi {

    @Configuration("Name endings that make an interface a screen contract. The rest of the name is the feature prefix")
    private val contractSuffixes: List<String> by config(listOf("Screen"))

    @Configuration("What may follow the feature prefix in the name of a component")
    private val componentSuffixes: List<String> by config(listOf("Component"))

    @Configuration("What may follow the feature prefix in the name of an Android entry composable")
    private val entryPointSuffixes: List<String> by config(listOf("ScreenUi"))

    @Configuration("Words in a name that mark a preview or a test double, which is neither a component nor an entry point")
    private val testDoubleWords: List<String> by config(listOf("Preview", "Mock", "Fake", "Stub"))

    @Configuration("Other names on purpose, each as `<qualified contract>=<name of the component or the entry point>`")
    private val aliases: List<String> by config(emptyList<String>()) { aliases -> aliases.onEach(::requireAlias) }

    private val contracts by lazy { ScreenContracts(contractSuffixes, testDoubleWords) }

    override fun visitClass(klass: KtClass) {
        super.visitClass(klass)
        val name = klass.name ?: return
        if (!klass.canBeComponent()) return
        analyze(klass) { componentProblem(klass, name) }?.let { report(klass, it) }
    }

    override fun visitNamedFunction(function: KtNamedFunction) {
        super.visitNamedFunction(function)
        val name = function.name ?: return
        if (function.annotationEntries.isEmpty() || !function.containingKtFile.isInSourceSetWithoutVariants()) return
        analyze(function) { entryPointProblem(function, name) }?.let { report(function, it) }
    }

    private fun KaSession.componentProblem(klass: KtClass, name: String): String? = with(contracts) {
        val contract = contractsOf(klass)?.singleOrNull() ?: return null
        val expected = expectedNames(contract, componentSuffixes)
        val files = sourceFiles()
        val contractFile = contract.declaration?.containingFile as? KtFile
        val isOnlyComponent = name !in expected.accepted &&
            !klass.isTestDouble(contract) &&
            !isDecorator(klass, contract) &&
            contractFile in files &&
            contractFile?.sourceSet() == klass.containingKtFile.sourceSet() &&
            !hasOtherImplementation(contract, klass, files) &&
            !hasUnrelatedClass(expected.names, files)
        if (!isOnlyComponent) return null
        "$name is the only implementation of ${contract.name}, but its name is not ${expected.text}. " +
            "$WHY Fix: rename the class to ${expected.text}, or implement the contract it belongs to."
    }

    private fun KaSession.entryPointProblem(function: KtNamedFunction, name: String): String? = with(contracts) {
        if (!isComposable(function)) return null
        val contract = contractsOf(function)?.singleOrNull() ?: return null
        val expected = expectedNames(contract, entryPointSuffixes)
        if (name in expected.accepted || entryPointRole(function, contract) != EntryPointRole.ENTRY_POINT) return null
        val files = sourceFiles()
        val others = composablesWith(contract, files) - function
        val isOnlyEntryPoint = others.none { it.name in expected.accepted || entryPointRole(it, contract) != EntryPointRole.OTHER } &&
            !hasTypeAlias(contract, files) &&
            !listsDestinations(contract, files) &&
            !hasUnrelatedComposable(expected.names, files)
        if (!isOnlyEntryPoint) return null
        "Android entry point $name takes ${contract.name}, but its name is not ${expected.text}. " +
            "$WHY Fix: rename the function to ${expected.text}, or take the contract it belongs to."
    }

    private fun expectedNames(contract: ScreenContract, suffixes: List<String>): ExpectedNames {
        val aliasPrefix = "${contract.qualifiedName}="
        return ExpectedNames(
            names = suffixes.map { contract.featurePrefix + it },
            aliases = aliases.filter { it.startsWith(aliasPrefix) }.map { it.removePrefix(aliasPrefix) },
        )
    }

    /** The name alone is the identity in the baseline: detekt's own identity of a function changes with each parameter. */
    private fun report(declaration: KtNamedDeclaration, message: String) {
        report(Finding(Entity.from(declaration.nameIdentifier ?: declaration), message))
    }

    private class ExpectedNames(
        val names: List<String>,
        aliases: List<String>,
    ) {
        val accepted: Set<String> = (names + aliases).toSet()
        val text: String = names.joinToString(" or ")
    }

    companion object {
        const val DESCRIPTION = "The component and the Android entry point of a screen carry the feature prefix of its contract."
        private const val WHY =
            "Why: people and agents find the contract, the component and the platform screens of a feature by their shared prefix."
        private val ALIAS = Regex("""[\w.]+=\w+""")

        private fun requireAlias(alias: String) {
            require(ALIAS.matches(alias)) {
                "futured > ScreenNamePairing > aliases: '$alias' is not `<qualified contract>=<name>`. " +
                    "Why: an alias holds for one contract only. " +
                    "Fix: write for example `com.example.CheckoutScreen=GuestCheckoutComponent`."
            }
        }
    }
}
