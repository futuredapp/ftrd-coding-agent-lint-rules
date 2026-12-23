package app.futured.lint.detekt

import org.jetbrains.kotlin.analysis.api.KaExperimentalApi
import org.jetbrains.kotlin.analysis.api.KaSession
import org.jetbrains.kotlin.analysis.api.projectStructure.KaSourceModule
import org.jetbrains.kotlin.analysis.api.symbols.KaClassKind
import org.jetbrains.kotlin.analysis.api.symbols.KaClassSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaNamedClassSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaSymbolModality
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDelegatedSuperTypeEntry
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtTypeAlias
import org.jetbrains.kotlin.psi.KtTypeReference
import org.jetbrains.kotlin.psi.psiUtil.parentsWithSelf

/** A screen contract such as `shop.checkout.CheckoutScreen` with the feature prefix `Checkout`. [declaration] is null in a library. */
internal class ScreenContract(
    val id: ClassId,
    val featurePrefix: String,
    val declaration: KtClass?,
) {
    val name: String = id.shortClassName.asString()
    val qualifiedName: String = id.asFqNameString()
}

/** What a composable that takes a contract is to that contract. */
internal enum class EntryPointRole { ENTRY_POINT, UNCLEAR, OTHER }

/** Finds screen contracts and what a compilation does with them. */
internal class ScreenContracts(
    private val contractSuffixes: List<String>,
    private val testDoubleWords: List<String>,
) {

    /** The contracts among the direct supertypes, or null when an unresolved one may be a contract. */
    fun KaSession.contractsOf(klass: KtClassOrObject): List<ScreenContract>? =
        contractsIn(klass.superTypeListEntries.mapNotNull { it.typeReference })

    /** The contracts among the parameters, or null when an unresolved one may be a contract. */
    fun KaSession.contractsOf(function: KtNamedFunction): List<ScreenContract>? =
        contractsIn(function.valueParameters.mapNotNull { it.typeReference })

    /** Every file of the compilation, or none when the code is not in a source module. */
    @OptIn(KaExperimentalApi::class)
    fun KaSession.sourceFiles(): List<KtFile> = (useSiteModule as? KaSourceModule)?.psiRoots.orEmpty().filterIsInstance<KtFile>()

    /**
     * Whether something besides [component] implements [contract], or can do so out of sight of its supertype list.
     * Each indirect implementation starts at a class, an interface or a type alias that names the contract, so the direct ones are enough.
     */
    fun KaSession.hasOtherImplementation(contract: ScreenContract, component: KtClass, files: List<KtFile>): Boolean =
        hasTypeAlias(contract, files) || implementations(contract, files).any {
            // An `actual` class is the same class as its `expect` one.
            it.getClassId() != component.getClassId() && !it.isTestDouble(contract)
        }

    /** Whether [klass] wraps another implementation, as in `CheckoutScreen by screen`. */
    fun KaSession.isDecorator(klass: KtClass, contract: ScreenContract): Boolean =
        klass.superTypeListEntries.any { it is KtDelegatedSuperTypeEntry && classIdOf(it.typeReference) == contract.id }

    fun KaSession.hasTypeAlias(contract: ScreenContract, files: List<KtFile>): Boolean =
        files.declarations<KtTypeAlias>(contract.name).any { classIdOf(it.getTypeReference()) == contract.id }

    /** Whether a class has one of [names] and implements no contract, so a component can't take the name. */
    fun KaSession.hasUnrelatedClass(names: List<String>, files: List<KtFile>): Boolean = names.any { name ->
        files.declarations<KtClassOrObject>(name).any { it.name == name && contractsOf(it).isNullOrEmpty() }
    }

    /** Whether a composable has one of [names] and takes no contract, so an entry point can't take the name. */
    fun KaSession.hasUnrelatedComposable(names: List<String>, files: List<KtFile>): Boolean = names.any { name ->
        files.declarations<KtNamedFunction>(name).any { it.name == name && isComposable(it) && contractsOf(it).isNullOrEmpty() }
    }

    /** Whether an object, an enum or a data class implements [contract]: a tab or a route, which has no screen of its own. */
    fun KaSession.listsDestinations(contract: ScreenContract, files: List<KtFile>): Boolean =
        implementations(contract, files).any { it.isDestination() && !it.isTestDouble(contract) } ||
            (contract.declaration == null && compiledNeighbours(contract).any { isDestinationOf(contract, it) })

    /** The composables that take [contract], or an unresolved type that may be a contract. */
    fun KaSession.composablesWith(contract: ScreenContract, files: List<KtFile>): List<KtNamedFunction> =
        files.declarations<KtNamedFunction>(contract.name).filter { function ->
            isComposable(function) && contractsOf(function)?.any { it.id == contract.id } != false
        }

    fun KaSession.isComposable(function: KtNamedFunction): Boolean =
        function.annotationEntries.isNotEmpty() && COMPOSABLE in function.symbol.annotations

    fun KaSession.entryPointRole(function: KtNamedFunction, contract: ScreenContract): EntryPointRole {
        val taken = contractsOf(function)
        return when {
            function.isLocal || function.isPrivate() || function.isTestDouble(contract) -> EntryPointRole.OTHER
            taken != null && taken.size > 1 -> EntryPointRole.OTHER
            function.valueParameters.any { it.isComposableSlot() } || !function.symbol.returnType.isUnitType -> EntryPointRole.OTHER
            taken == null || !function.isPlain() -> EntryPointRole.UNCLEAR
            function.valueParameters.all { isContractItself(it, contract) || it.isOptionalForCaller() } -> EntryPointRole.ENTRY_POINT
            else -> EntryPointRole.UNCLEAR
        }
    }

    /** Whether the declaration, or one around it such as `object CheckoutScreenPreviews`, is a preview or a test double. */
    fun KtNamedDeclaration.isTestDouble(contract: ScreenContract): Boolean {
        // The feature itself may be a preview, as in `PhotoPreviewScreen`.
        val contractWords = contract.name.words()
        return parentsWithSelf.filterIsInstance<KtNamedDeclaration>().any { declaration ->
            hasTestDoubleWord(declaration.name.orEmpty().words() - contractWords) || declaration.isPreview()
        }
    }

    private fun hasTestDoubleWord(words: Set<String>): Boolean =
        words.any { word -> testDoubleWords.any { word.startsWith(it, ignoreCase = true) } }

    private fun KaSession.contractsIn(types: List<KtTypeReference>): List<ScreenContract>? {
        val symbols = types.map { it to it.type.expandedSymbol }
        val hasUnknownContract = symbols.any { (type, symbol) -> symbol == null && featurePrefix(type.shortName()) != null }
        return if (hasUnknownContract) null else symbols.mapNotNull { (_, symbol) -> contract(symbol) }
    }

    private fun contract(symbol: KaClassSymbol?): ScreenContract? {
        val id = symbol?.classId ?: return null
        val prefix = featurePrefix(id.shortClassName.asString()) ?: return null
        if (symbol.classKind != KaClassKind.INTERFACE || symbol.modality == KaSymbolModality.SEALED) return null
        return ScreenContract(id, prefix, symbol.psi as? KtClass)
    }

    /** `Checkout` for `CheckoutScreen`, and null for `Screen`, which names no feature. */
    private fun featurePrefix(name: String?): String? =
        contractSuffixes.filter { name != null && name.length > it.length && name.endsWith(it) }
            .maxByOrNull { it.length }
            ?.let { name?.removeSuffix(it) }

    private fun KaSession.implementations(contract: ScreenContract, files: List<KtFile>): List<KtClassOrObject> =
        files.declarations<KtClassOrObject>(contract.name)
            .filter { klass -> klass.superTypeListEntries.any { classIdOf(it.typeReference) == contract.id } }

    private fun KaSession.classIdOf(type: KtTypeReference?): ClassId? = type?.type?.expandedSymbol?.classId

    /** The classes in the package of a compiled [contract] and in the contract itself. A library has no files to search. */
    private fun KaSession.compiledNeighbours(contract: ScreenContract): Sequence<KaNamedClassSymbol> {
        val siblings = findPackage(contract.id.packageFqName)?.packageScope?.classifiers.orEmpty()
        val nested = findClass(contract.id)?.staticDeclaredMemberScope?.classifiers.orEmpty()
        return (siblings + nested).filterIsInstance<KaNamedClassSymbol>()
    }

    private fun KaSession.isDestinationOf(contract: ScreenContract, symbol: KaNamedClassSymbol): Boolean = with(symbol) {
        val isDestination = isData || isInline || classKind.isObject || classKind == KaClassKind.ENUM_CLASS
        isDestination &&
            !hasTestDoubleWord(name.asString().words() - contract.name.words()) &&
            superTypes.any { it.expandedSymbol?.classId == contract.id }
    }

    /** The contract, never null: a screen without its contract has nothing to show. */
    private fun KaSession.isContractItself(parameter: KtParameter, contract: ScreenContract): Boolean =
        classIdOf(parameter.typeReference) == contract.id && parameter.typeReference?.isNullableType() == false

    private companion object {
        val COMPOSABLE = ClassId.fromString("androidx/compose/runtime/Composable")
    }
}
