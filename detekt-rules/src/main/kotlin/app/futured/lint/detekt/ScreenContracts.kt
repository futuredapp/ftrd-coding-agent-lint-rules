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
    fun KaSession.linksOf(function: KtNamedFunction): ContractLinks {
        val types = inputTypesOf(function)
        val parts = types.flatMap { partsOf(it) }
        // A callback that gets a contract doesn't hold one.
        val held = types.flatMap { partsOf(it, withFunctionTypes = false) }
        return ContractLinks(
            contracts = held.flatMap { mostSpecificContracts(it.withSupertypes(this)) },
            isComplete = parts.none { part -> part.withSupertypes(this).any { it is KaErrorType } },
        )
    }

    /** Whether [klass] implements only [contract] and doesn't wrap it. An `expect` class and its `actual` ones are one class. */
    fun KaSession.isOwnImplementation(klass: KtClass, contract: ScreenContract, compilation: ScreenCompilation): Boolean =
        compilation.partsOf(klass).all { linksOf(it).single?.id == contract.id && !isDecorator(it, contract) }

    /** The compilation of the analysed code, searched once for all its files, or null when the code is not in a source module. */
    @OptIn(KaExperimentalApi::class)
    fun KaSession.compilation(project: Project): ScreenCompilation? {
        val module = useSiteModule as? KaSourceModule ?: return null
        return ScreenCompilation.of(project, module, contractSuffixes) {
            val files = module.psiRoots.filterIsInstance<KtFile>()
            ScreenCompilation(files, implementationsIn(files), composablesIn(files))
        }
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

    private fun KaSession.supertypesOf(klass: KtClassOrObject): List<KaType> =
        klass.superTypeListEntries.mapNotNull { it.typeReference?.type }.flatMap { it.withSupertypes(this) }

    /** Whether something besides [component] implements [contract], also an interface or an abstract class that others can build on. */
    fun KaSession.hasOtherImplementation(contract: ScreenContract, component: KtClass, compilation: ScreenCompilation): Boolean =
        compilation.implementations(contract).any {
            // An `actual` class is the same class as its `expect` one.
            it.getClassId() != component.getClassId() && !testDoubles.run { isTestDouble(it, contract) }
        }

    /** Whether [klass] wraps another implementation, as in `CheckoutScreen by screen`. */
    private fun KaSession.isDecorator(klass: KtClassOrObject, contract: ScreenContract): Boolean =
        klass.superTypeListEntries.filterIsInstance<KtDelegatedSuperTypeEntry>()
            .any { entry -> entry.typeReference?.type?.withSupertypes(this).orEmpty().any { classIdOf(it) == contract.id } }

    /** Whether an object, an enum or a data class implements [contract]: a tab or a route, which has no screen of its own. */
    fun KaSession.listsDestinations(contract: ScreenContract, compilation: ScreenCompilation): Boolean =
        compilation.implementations(contract).any { it.isDestination() && !testDoubles.run { isTestDouble(it, contract) } } ||
            (contract.declaration == null && compiledNeighbours(contract).any { isDestinationOf(contract, it) })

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
        val suffix = contractSuffixes.filter { name.length > it.length && name.endsWith(it) }.maxByOrNull { it.length } ?: return null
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
