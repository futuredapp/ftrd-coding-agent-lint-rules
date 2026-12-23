package app.futured.lint.detekt

import org.jetbrains.kotlin.analysis.api.KaExperimentalApi
import org.jetbrains.kotlin.analysis.api.KaSession
import org.jetbrains.kotlin.analysis.api.projectStructure.KaSourceModule
import org.jetbrains.kotlin.analysis.api.symbols.KaClassKind
import org.jetbrains.kotlin.analysis.api.symbols.KaClassSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaNamedClassSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaSymbolModality
import org.jetbrains.kotlin.analysis.api.types.KaClassType
import org.jetbrains.kotlin.analysis.api.types.KaErrorType
import org.jetbrains.kotlin.analysis.api.types.KaFunctionType
import org.jetbrains.kotlin.analysis.api.types.KaType
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.psi.KtAnnotationEntry
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDelegatedSuperTypeEntry
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType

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

/** What a composable that takes a contract is to that contract. */
internal enum class EntryPointRole { ENTRY_POINT, UNCLEAR, OTHER }

/** Finds screen contracts and what a compilation does with them. Every answer comes from resolved types, none from a written name. */
internal class ScreenContracts(
    private val contractSuffixes: List<String>,
    private val testDoubles: ScreenTestDoubles,
) {

    /** The contracts [klass] implements, directly or through another type. */
    fun KaSession.linksOf(klass: KtClassOrObject): ContractLinks {
        val types = klass.superTypeListEntries.mapNotNull { it.typeReference?.type }
        val classes = types.flatMap { it.withSupertypes(this) }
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

    /** Every file of the compilation, or none when the code is not in a source module. */
    @OptIn(KaExperimentalApi::class)
    fun KaSession.sourceFiles(): List<KtFile> = (useSiteModule as? KaSourceModule)?.psiRoots.orEmpty().filterIsInstance<KtFile>()

    /** Whether something besides [component] implements [contract], also an interface or an abstract class that others can build on. */
    fun KaSession.hasOtherImplementation(contract: ScreenContract, component: KtClass, files: List<KtFile>): Boolean =
        implementations(contract, files).any {
            // An `actual` class is the same class as its `expect` one.
            it.getClassId() != component.getClassId() && !testDoubles.run { isTestDouble(it, contract) }
        }

    /** Whether [klass] wraps another implementation, as in `CheckoutScreen by screen`. */
    fun KaSession.isDecorator(klass: KtClass, contract: ScreenContract): Boolean =
        klass.superTypeListEntries.filterIsInstance<KtDelegatedSuperTypeEntry>()
            .any { entry -> entry.typeReference?.type?.withSupertypes(this).orEmpty().any { classIdOf(it) == contract.id } }

    /** Whether an object, an enum or a data class implements [contract]: a tab or a route, which has no screen of its own. */
    fun KaSession.listsDestinations(contract: ScreenContract, files: List<KtFile>): Boolean =
        implementations(contract, files).any { it.isDestination() && !testDoubles.run { isTestDouble(it, contract) } } ||
            (contract.declaration == null && compiledNeighbours(contract).any { isDestinationOf(contract, it) })

    /** The composables with [contract] in their signature. */
    fun KaSession.composablesWith(contract: ScreenContract, files: List<KtFile>): List<KtNamedFunction> =
        files.declarations<KtNamedFunction>().filter { isComposable(it) && contract in linksOf(it) }

    fun KaSession.isComposable(function: KtNamedFunction): Boolean = function.annotationEntries.any { annotationIdOf(it) == COMPOSABLE }

    fun KaSession.entryPointRole(function: KtNamedFunction, contract: ScreenContract): EntryPointRole {
        val returnType = function.symbol.returnType
        val links = linksOf(function)
        return when {
            function.isLocal || testDoubles.run { isTestDouble(function, contract) } -> EntryPointRole.OTHER
            !links.isComplete || returnType is KaErrorType || hasUnresolvedAnnotation(function) -> EntryPointRole.UNCLEAR
            // A host. It may call the other composables, which makes them its children.
            links.single == null -> EntryPointRole.UNCLEAR
            function.isPrivate() || !returnType.isUnitType || function.valueParameters.any { isSlot(it) } -> EntryPointRole.OTHER
            !function.isPlain() -> EntryPointRole.UNCLEAR
            function.valueParameters.all { isContractItself(it, contract) || isOptionalForCaller(it, contract) } ->
                EntryPointRole.ENTRY_POINT
            else -> EntryPointRole.UNCLEAR
        }
    }

    private fun KaSession.hasUnresolvedAnnotation(function: KtNamedFunction): Boolean =
        (function.annotationEntries + function.valueParameters.flatMap { it.annotationEntries }).any { annotationIdOf(it) == null }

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

    private fun KaSession.implementations(contract: ScreenContract, files: List<KtFile>): List<KtClassOrObject> =
        files.declarations<KtClassOrObject>().filter { klass ->
            klass.superTypeListEntries.any { entry ->
                entry.typeReference?.type?.withSupertypes(this).orEmpty().any { classIdOf(it) == contract.id }
            }
        }

    /** The type and every type inside it, such as `CheckoutScreen` in `List<CheckoutScreen>`. */
    private fun KaSession.partsOf(type: KaType, withFunctionTypes: Boolean = true): List<KaType> {
        val expanded = type.fullyExpandedType
        if (expanded is KaFunctionType && !withFunctionTypes) return emptyList()
        val arguments = (expanded as? KaClassType)?.typeArguments.orEmpty().mapNotNull { it.type }
        return listOf(expanded) + arguments.flatMap { partsOf(it, withFunctionTypes) }
    }

    private fun KaType.withSupertypes(session: KaSession): List<KaType> = with(session) {
        listOf(fullyExpandedType) + allSupertypes
    }

    private fun KaSession.classIdOf(type: KaType): ClassId? = type.expandedSymbol?.classId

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

    /** The contract, never null: a screen without its contract has nothing to show. */
    private fun KaSession.isContractItself(parameter: KtParameter, contract: ScreenContract): Boolean {
        val type = parameter.symbol.returnType
        return classIdOf(type) == contract.id && !type.isNullable
    }

    /** A callback, a `Modifier` or a parameter with a default: any caller can fill it, also a navigation host. */
    private fun KaSession.isOptionalForCaller(parameter: KtParameter, contract: ScreenContract): Boolean {
        val type = parameter.symbol.returnType.fullyExpandedType
        return classIdOf(type) != contract.id && (parameter.hasDefaultValue() || type is KaFunctionType || classIdOf(type) == MODIFIER)
    }

    /** `content: @Composable () -> Unit`, the mark of a scaffold. */
    private fun KaSession.isSlot(parameter: KtParameter): Boolean =
        partsOf(parameter.symbol.returnType).any { COMPOSABLE in it.annotations } || hasComposableAlias(parameter.symbol.returnType)

    /** The annotation of an aliased function type is on the alias, not on the type it stands for. */
    private fun KaSession.hasComposableAlias(type: KaType): Boolean {
        val alias = type.abbreviation?.symbol?.psi ?: return false
        return alias.collectDescendantsOfType<KtAnnotationEntry>().any { annotationIdOf(it) == COMPOSABLE }
    }

    private companion object {
        val COMPOSABLE = ClassId.fromString("androidx/compose/runtime/Composable")
        val MODIFIER = ClassId.fromString("androidx/compose/ui/Modifier")
    }
}
