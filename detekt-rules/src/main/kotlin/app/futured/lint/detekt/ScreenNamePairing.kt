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
import org.jetbrains.kotlin.psi.KtClassOrObject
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
 * It decides by resolved types, never by how the source spells them, and a type that does not resolve silences the rule.
 *
 * It reports only what the compilation proves, and is silent in every other case:
 * - A missing component, entry point or platform is never a finding. Konsist's `screen-has-component` covers the missing component.
 * - A component is reported only when it is the single implementation of its contract. Components that share a contract have free names.
 *   Another class, object or sub-interface of the contract counts as another implementation, a test double does not.
 * - A component is compared only with a contract in the same module and source set, because another one can hold a second implementation.
 * - An entry point is reported only when no composable with the contract has the right name and none may be the entry point or its host.
 *   Previews, test doubles, private composables, scaffolds with a composable slot and composables that return a value are neither.
 *   A second contract, a receiver, a generic, a nullable contract or a required parameter that is no callback silences the rule.
 * - A composable that another one with the same contract calls is its child. The entry point's own children, previews
 *   and test doubles don't count as callers.
 * - An entry point is checked in `main`, `commonMain` and `androidMain` only, so a desktop window is not.
 * - An interface that is sealed, or that an object, an enum or a data class implements, lists destinations and is no contract.
 * - Nothing is reported when the expected name is taken at the top level of the package.
 *
 * Known gaps:
 * - It sees one compilation. A second component in another module or in `iosMain` is invisible to it,
 *   and so is the entry point when a module holds only a public child composable of it. List such a name in [aliases].
 * - Any composable with the right name and the contract keeps the rule silent, even one that is a preview or a scaffold.
 * - `expect` and `actual` entry points are not checked.
 * - The rule needs type resolution, so detekt skips it in code that only iOS compiles, such as `iosMain`.
 * - It doesn't check Swift: the names of SwiftUI views and their models are up to the review.
 */
class ScreenNamePairing(
    config: Config = Config.empty,
) : Rule(config, DESCRIPTION),
    RequiresAnalysisApi {

    @Configuration("Name endings that make an interface a screen contract. The rest of the name is the feature prefix")
    private val contractSuffixes: List<String> by config(listOf("Screen")) { requireSuffixes("contractSuffixes", it) }

    @Configuration("What may follow the feature prefix in the name of a component")
    private val componentSuffixes: List<String> by config(listOf("Component")) { requireSuffixes("componentSuffixes", it) }

    @Configuration("What may follow the feature prefix in the name of an Android entry composable")
    private val entryPointSuffixes: List<String> by config(listOf("ScreenUi")) { requireSuffixes("entryPointSuffixes", it) }

    @Configuration("Whole words in a name that mark a preview or a test double, which is neither a component nor an entry point")
    private val testDoubleWords: List<String> by config(DEFAULT_TEST_DOUBLE_WORDS)

    @Configuration("Other names on purpose, each as `<qualified contract>=<name of the component or the entry point>`")
    private val aliases: List<Pair<String, String>> by config(emptyList<String>()) { aliases -> aliases.map(::parseAlias) }

    private val testDoubles by lazy { ScreenTestDoubles(testDoubleWords) }
    private val contracts by lazy { ScreenContracts(contractSuffixes, testDoubles) }

    /** Reads the options before the first declaration, so a wrong one fails also in a project without a mismatch. */
    override fun preVisit(root: KtFile) {
        super.preVisit(root)
        listOf(contractSuffixes, componentSuffixes, entryPointSuffixes, testDoubleWords, aliases)
    }

    override fun visitClass(klass: KtClass) {
        super.visitClass(klass)
        val name = klass.name ?: return
        if (!klass.canBeComponent()) return
        analyze(klass) { componentProblem(klass, name) }?.let { report(it) }
    }

    override fun visitNamedFunction(function: KtNamedFunction) {
        super.visitNamedFunction(function)
        val name = function.name ?: return
        if (function.annotationEntries.isEmpty() || !function.containingKtFile.isInSharedOrAndroidSourceSet()) return
        analyze(function) { entryPointProblem(function, name) }?.let { report(it) }
    }

    private fun KaSession.componentProblem(klass: KtClass, name: String): Finding? = with(contracts) {
        val contract = linksOf(klass).single ?: return null
        val expected = expectedNames(contract, componentSuffixes)
        if (name in expected.accepted) return null
        val compilation = compilation(klass.project) ?: return null
        val contractFile = contract.declaration?.containingFile as? KtFile
        val isOnlyComponent = !testDoubles.run { isTestDouble(klass, contract) } &&
            !isDecorator(klass, contract) &&
            contractFile in compilation.files &&
            contractFile?.sourceSet() == klass.containingKtFile.sourceSet() &&
            !isNameTaken(expected, klass, compilation.files) &&
            !hasOtherImplementation(contract, klass, compilation)
        if (!isOnlyComponent) return null
        finding(
            klass,
            contract,
            "$name is the only implementation of ${contract.name}, but its name is not ${expected.text}. " +
                "$WHY Fix: rename the class to ${expected.text}, or implement the contract it belongs to.",
        )
    }

    private fun KaSession.entryPointProblem(function: KtNamedFunction, name: String): Finding? = with(contracts) {
        if (!isComposable(function)) return null
        val contract = linksOf(function).single ?: return null
        val expected = expectedNames(contract, entryPointSuffixes)
        if (name in expected.accepted || entryPointRole(function, contract) != EntryPointRole.ENTRY_POINT) return null
        val compilation = compilation(function.project) ?: return null
        val others = compilation.composables(contract) - function
        val isOnlyEntryPoint = others.none { it.name in expected.accepted || entryPointRole(it, contract) != EntryPointRole.OTHER } &&
            !isNameTaken(expected, function, compilation.files) &&
            !listsDestinations(contract, compilation) &&
            !isChild(function, contract, others)
        if (!isOnlyEntryPoint) return null
        finding(
            function,
            contract,
            "Android entry point $name takes ${contract.name}, but its name is not ${expected.text}. " +
                "$WHY Fix: rename the function to ${expected.text}, or take the contract it belongs to.",
        )
    }

    /** Whether the package has the expected name already. A declaration that is itself named after the wrong contract gives it up. */
    private fun KaSession.isNameTaken(expected: ExpectedNames, declaration: KtNamedDeclaration, files: List<KtFile>): Boolean =
        files.topLevelNamed(expected.names, declaration).any { other ->
            val (links, suffixes) = when (other) {
                is KtClassOrObject -> with(contracts) { linksOf(other) } to componentSuffixes
                is KtNamedFunction -> with(contracts) { linksOf(other) } to entryPointSuffixes
                else -> return true
            }
            val contract = links.single
            contract == null || other.name in expectedNames(contract, suffixes).accepted
        }

    private fun expectedNames(contract: ScreenContract, suffixes: List<String>) = ExpectedNames(
        names = suffixes.map { contract.featurePrefix + it },
        aliases = aliases.filter { (qualifiedName, _) -> qualifiedName == contract.qualifiedName }.map { (_, name) -> name },
    )

    /**
     * The name and the contract are the identity in the baseline: two overloads stay apart,
     * and unlike detekt's own identity of a function it holds when another parameter changes.
     */
    private fun finding(declaration: KtNamedDeclaration, contract: ScreenContract, message: String): Finding {
        val name = Entity.from(declaration.nameIdentifier ?: declaration)
        return Finding(Entity("${name.signature}(${contract.qualifiedName})", name.location, name.ktElement), message)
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
        private val DEFAULT_TEST_DOUBLE_WORDS =
            listOf("Preview", "Previews", "Mock", "Mocks", "Fake", "Fakes", "Stub", "Stubs")
        private const val IDENTIFIER = """(?:[\p{L}\p{Nl}_][\p{L}\p{Nl}\p{Nd}_]*|`[^`\r\n]+`)"""
        private val ALIAS = Regex("""($IDENTIFIER(?:\.$IDENTIFIER)*)=($IDENTIFIER)""")

        /** The qualified name of the contract and the other name, both without backticks, as the compiler gives them. */
        private fun parseAlias(alias: String): Pair<String, String> {
            val match = requireNotNull(ALIAS.matchEntire(alias)) {
                "futured > ScreenNamePairing > aliases: '$alias' is not `<qualified contract>=<name>`. " +
                    "Why: an alias holds for one contract only. " +
                    "Fix: write for example `com.example.CheckoutScreen=GuestCheckoutComponent`."
            }
            val (contract, name) = match.destructured
            return contract.replace("`", "") to name.replace("`", "")
        }

        private fun requireSuffixes(option: String, suffixes: List<String>): List<String> {
            require(suffixes.isNotEmpty() && suffixes.none { it.isBlank() }) {
                "futured > ScreenNamePairing > $option: the list is empty or has a blank suffix. " +
                    "Why: the rule can't tell which name to expect. " +
                    "Fix: list at least one suffix, or delete the option to get the team default."
            }
            return suffixes
        }
    }
}
