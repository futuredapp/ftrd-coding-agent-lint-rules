package app.futured.lint.detekt

import com.intellij.openapi.project.Project
import org.jetbrains.kotlin.analysis.api.KaExperimentalApi
import org.jetbrains.kotlin.analysis.api.KaSession
import org.jetbrains.kotlin.analysis.api.projectStructure.KaSourceModule
import org.jetbrains.kotlin.analysis.api.symbols.KaClassKind
import org.jetbrains.kotlin.analysis.api.symbols.KaClassSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaNamedClassSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaSymbolModality
import org.jetbrains.kotlin.analysis.api.types.KaErrorType
import org.jetbrains.kotlin.analysis.api.types.KaType
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDelegatedSuperTypeEntry
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtTypeAlias

/** Finds screen contracts and what a compilation does with them. Every answer comes from resolved types, none from a written name. */
internal class ScreenContracts(
    private val contractSuffixes: List<String>,
    private val testDoubles: ScreenTestDoubles,
) {

    /** The contracts [klass] implements, directly or through another type. */
    fun KaSession.linksOf(klass: KtClassOrObject): ContractLinks {
        val classes = supertypesOf(klass)
        return ContractLinks(mostSpecificContracts(classes), classes.none { it is KaErrorType })
    }

    /** The contracts in the signature of [function]: its parameters, receiver, context and generic bounds, also inside a `List`. */
    @OptIn(KaExperimentalApi::class)
    fun KaSession.linksOf(function: KtNamedFunction): ContractLinks {
        val symbol = function.symbol
        val types = symbol.valueParameters.map { it.returnType } +
            listOfNotNull(symbol.receiverParameter?.returnType) +
            symbol.contextParameters.map { it.returnType } +
            symbol.typeParameters.flatMap { it.upperBounds }
        val parts = types.flatMap { partsOf(it) }
        // A callback that gets a contract doesn't hold one.
        val held = types.flatMap { partsOf(it, withFunctionTypes = false) }
        return ContractLinks(
            contracts = held.flatMap { mostSpecificContracts(it.withSupertypes(this)) },
            isComplete = parts.none { part -> part.withSupertypes(this).any { it is KaErrorType } },
        )
    }

    /**
     * Whether [klass] implements only [contract], doesn't wrap it, and nothing else implements it.
     * An interface or an abstract class counts too, because others can build on it.
     */
    fun KaSession.isOnlyImplementation(klass: KtClass, contract: ScreenContract, compilation: ScreenCompilation): Boolean {
        val parts = partsOf(klass, compilation)
        return parts.all { it != null && linksOf(it).single?.id == contract.id && !isDecorator(it, contract) } &&
            compilation.implementations(contract).all { it in parts || testDoubles.run { isTestDouble(it, contract) } }
    }

    /** The compilation of the analysed code, searched once for all its files, or null when the code is not in a source module. */
    @OptIn(KaExperimentalApi::class)
    fun KaSession.compilation(project: Project): ScreenCompilation? {
        val module = useSiteModule as? KaSourceModule ?: return null
        return ScreenCompilation.of(project, module, contractSuffixes) {
            val files = module.psiRoots.filterIsInstance<KtFile>()
            ScreenCompilation(files, implementationsIn(files), composablesIn(files))
        }
    }

    /** Whether an object, an enum or a data class implements [contract]: a tab or a route, which has no screen of its own. */
    fun KaSession.listsDestinations(contract: ScreenContract, compilation: ScreenCompilation): Boolean =
        compilation.implementations(contract).any { it.isDestination() && !testDoubles.run { isTestDouble(it, contract) } } ||
            (contract.declaration == null && compiledNeighbours(contract).any { isDestinationOf(contract, it) })

    /** [klass], or an `expect` class with its `actual` ones, also behind a type alias. A part that can't be found is null. */
    private fun KaSession.partsOf(klass: KtClass, compilation: ScreenCompilation): List<KtClassOrObject?> {
        if (!klass.isExpect()) return listOf(klass)
        val actual = (compilation.declarationsOf(klass) - klass).map { part ->
            val target = if (part is KtTypeAlias) part.getTypeReference()?.type?.expandedSymbol?.psi else part
            target as? KtClassOrObject
        }
        return actual.ifEmpty { listOf(null) } + klass
    }

    private fun KaSession.implementationsIn(files: List<KtFile>): Map<ClassId, List<KtClassOrObject>> =
        files.declarations<KtClassOrObject>()
            .flatMap { klass -> supertypesOf(klass).mapNotNull { classIdOf(it) }.distinct().map { it to klass } }
            .groupBy({ (id, _) -> id }, { (_, klass) -> klass })

    private fun KaSession.composablesIn(files: List<KtFile>): Map<ClassId, List<KtNamedFunction>> =
        files.declarations<KtNamedFunction>()
            .filter { isComposable(it) }
            .flatMap { function -> linksOf(function).contracts.map { it.id }.distinct().map { it to function } }
            .groupBy({ (id, _) -> id }, { (_, function) -> function })

    /** Whether [klass] wraps another implementation, as in `CheckoutScreen by screen`. */
    private fun KaSession.isDecorator(klass: KtClassOrObject, contract: ScreenContract): Boolean =
        klass.superTypeListEntries.filterIsInstance<KtDelegatedSuperTypeEntry>()
            .any { entry -> entry.typeReference?.type?.withSupertypes(this).orEmpty().any { classIdOf(it) == contract.id } }

    /** The contracts among [types] that no other of them extends: `CheckoutScreen` and not its general `BaseScreen`. */
    private fun KaSession.mostSpecificContracts(types: List<KaType>): List<ScreenContract> {
        val symbols = types.mapNotNull { it.expandedSymbol }.distinctBy { it.classId }.filter { contract(it) != null }
        return symbols
            .filter { symbol -> symbols.none { it.classId != symbol.classId && it.isSubClassOf(symbol) } }
            .mapNotNull { contract(it) }
    }

    private fun contract(symbol: KaClassSymbol): ScreenContract? {
        val id = symbol.classId ?: return null
        val name = id.shortClassName.asString()
        // `Screen` alone names no feature.
        val suffix = contractSuffixes.filter { name.hasPrefixBefore(it) }.maxByOrNull { it.length } ?: return null
        if (symbol.classKind != KaClassKind.INTERFACE || symbol.modality == KaSymbolModality.SEALED) return null
        return ScreenContract(id, name.removeSuffix(suffix), symbol.psi as? KtClass)
    }

    /** The classes in the package of a compiled [contract] and in the contract itself. A library has no files to search. */
    private fun KaSession.compiledNeighbours(contract: ScreenContract): Sequence<KaNamedClassSymbol> {
        val siblings = findPackage(contract.id.packageFqName)?.packageScope?.classifiers.orEmpty()
        val nested = findClass(contract.id)?.staticDeclaredMemberScope?.classifiers.orEmpty()
        return (siblings + nested).filterIsInstance<KaNamedClassSymbol>()
    }

    private fun KaSession.isDestinationOf(contract: ScreenContract, symbol: KaNamedClassSymbol): Boolean = with(symbol) {
        val isDestination = isData || isInline || classKind.isObject || classKind == KaClassKind.ENUM_CLASS
        isDestination && !testDoubles.hasWord(name.asString(), contract) && superTypes.any { classIdOf(it) == contract.id }
    }
}

/** A screen contract such as `shop.checkout.CheckoutScreen` with the feature prefix `Checkout`. [declaration] is null in a library. */
internal class ScreenContract(
    val id: ClassId,
    val featurePrefix: String,
    val declaration: KtClass?,
) {
    val name: String = id.shortClassName.asString()
    val qualifiedName: String = id.asFqNameString()
}

/** The [contracts] a declaration is tied to, each as often as it occurs. [isComplete] is false when a type did not resolve. */
internal class ContractLinks(
    val contracts: List<ScreenContract>,
    val isComplete: Boolean,
) {
    /** The contract, when nothing else in the declaration can be one. */
    val single: ScreenContract? get() = contracts.singleOrNull().takeIf { isComplete }

    operator fun contains(contract: ScreenContract): Boolean = contracts.any { it.id == contract.id }
}
