package app.futured.lint.detekt.layout

import app.futured.lint.detekt.layout.DeclarationRole.COMPOSABLE
import app.futured.lint.detekt.layout.DeclarationRole.ERROR_TEMPLATE
import app.futured.lint.detekt.layout.DeclarationRole.PREVIEW
import app.futured.lint.detekt.layout.DeclarationRole.PREVIEW_HELPER
import app.futured.lint.detekt.layout.DeclarationRole.UNKNOWN
import org.jetbrains.kotlin.analysis.api.KaSession
import org.jetbrains.kotlin.analysis.api.symbols.KaCallableSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaClassSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaFunctionSymbol
import org.jetbrains.kotlin.analysis.api.types.KaClassType
import org.jetbrains.kotlin.analysis.api.types.KaType
import org.jetbrains.kotlin.analysis.api.types.KaTypeArgumentWithVariance
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtObjectDeclaration
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtTypeAlias
import org.jetbrains.kotlin.psi.KtTypeParameterListOwner

/**
 * The declaration a file is about, as far as the declarations prove it.
 * [main] is empty when they don't, or when two candidates remain. A composable can have overloads, so there can be more than one.
 */
internal class FileOwner(
    val main: Set<KtNamedDeclaration> = emptySet(),
    /** The classes and objects in the file that implement [main], when that is an interface. */
    val implementations: Set<KtClassOrObject> = emptySet(),
    /** Set when the name of the file is not the one of [main], and ktlint's `filename` does not say so. */
    val misnamed: Misnamed? = null,
) {
    /** [namesake] is the type that the file is named after instead, if any. */
    class Misnamed(
        val main: KtClassOrObject,
        val namesake: KtClassOrObject?,
    )
}

/**
 * Finds the [FileOwner] of [file]. [baseName] is the name of the file without `.kt` and without a platform suffix such as `.ios`.
 *
 * Two things can prove an owner. The first is the name of the file, also that of a function when nothing else is visible.
 * The second is how the types relate: one interface that a class in the file implements,
 * or one regular class, or else one use case, whose signatures need every other type.
 * When the two disagree, the relation wins only over a type that is clearly a part of the owner:
 * the only implementation, such as `DefaultCatalog` of `Catalog`, or a model, such as `SearchResult` of `Search`.
 *
 * A data class proves nothing about the interface it implements, because it can be a model with a shared property.
 * It counts as the implementation only when the interface is the owner for another reason.
 */
internal class FileOwnerFinder(
    file: KtFile,
    private val baseName: String,
    private val roles: Map<KtDeclaration, DeclarationRole>,
    private val useCases: UseCaseContracts,
) {
    private val declarations = file.declarations
    private val classes = declarations.filterIsInstance<KtClassOrObject>().filter { roles[it] !in FOR_PREVIEWS }
    private val visibleTypes = classes.filter { it.isVisible() && roles[it] != ERROR_TEMPLATE }
    private val functions = declarations.filterIsInstance<KtNamedFunction>().filter { it.isVisible() && roles[it] !in FOR_PREVIEWS }

    /** Those that may be the main composable. Without the annotation class nobody can tell. */
    private val composables = functions.filter { roles[it] in setOf(COMPOSABLE, UNKNOWN) }

    private val supertypes = mutableMapOf<KtClassOrObject, Set<KtClassOrObject>>()

    fun find(): FileOwner {
        val namedType = visibleTypes.find { it.name == baseName }
        val namedFunctions = functions.filter { it.name == baseName && (it.receiverTypeReference == null || it in composables) }
        val namedAlias = declarations.find { it is KtTypeAlias && it.isVisible() && it.name == baseName } as KtTypeAlias?
        return when {
            namedFunctions.any { it in composables } ->
                if (namedType == null && namedFunctions.any { roles[it] == COMPOSABLE }) FileOwner(namedFunctions.toSet()) else FileOwner()

            namedType != null -> ownerNamed(namedType)

            namedAlias != null -> FileOwner(setOf(namedAlias))

            else -> onlyFunctionWithName()?.let { FileOwner(it) } ?: ownerWithoutName()
        }
    }

    /** A function starts in lower case and its file does not, so that is no other name. All its overloads together are the owner. */
    private fun onlyFunctionWithName(): Set<KtNamedFunction>? {
        val visible = visibleDeclarations()
        val named = visible.filterIsInstance<KtNamedFunction>()
            .filter { it.name?.replaceFirstChar(Char::uppercaseChar) == baseName && roles[it] != UNKNOWN }
        return named.toSet().takeIf { named.isNotEmpty() && named.size == visible.size }
    }

    private fun visibleDeclarations(): List<KtNamedDeclaration> =
        declarations.filterIsInstance<KtNamedDeclaration>().filter { it.isVisible() && roles[it] !in FOR_PREVIEWS }

    /** A template can have the name of the file, but it is never the main declaration. */
    private fun ownerWithoutName(): FileOwner {
        if (composables.isNotEmpty()) return FileOwner(setOfNotNull(onlyComposable()))
        val namedTemplate = classes.find { roles[it] == ERROR_TEMPLATE && it.isVisible() && it.name == baseName }
        return ownerByRelation()?.let { ownerOf(it, namedTemplate) } ?: FileOwner()
    }

    private fun ownerNamed(named: KtClassOrObject): FileOwner {
        // An internal type is no competitor of a public one with the name of the file.
        val competitors = visibleTypes.filter { it.isPublic() || !named.isPublic() }
        val related = ownerByRelation()?.takeIf { it in competitors }
        return when {
            roles[named] == UNKNOWN -> FileOwner()

            related == named -> ownerOf(named, namesake = named)

            related != null -> if (isPartOf(related, named) && composables.isEmpty()) ownerOf(related, namesake = named) else FileOwner()

            // Another type may own this one, and only the proof is missing.
            interfaces().any { it in competitors && named in implementationsOf(it) } -> FileOwner()

            named.isModel() && competitors.any { !it.isModel() && named in typesNeededBy(setOf(it)) } -> FileOwner()

            else -> ownerOf(named, namesake = named)
        }
    }

    private fun isPartOf(owner: KtClassOrObject, named: KtClassOrObject): Boolean {
        val name = named.name.orEmpty()
        val ownerName = owner.name.orEmpty()
        return if (owner.isInterface()) {
            implementationsOf(owner) == setOf(named) && ownerName in name
        } else {
            named.isModel() && name.startsWith(ownerName)
        }
    }

    private fun ownerOf(type: KtClassOrObject, namesake: KtClassOrObject?): FileOwner {
        val implementations = if (type.isInterface()) implementationsOf(type).ifEmpty { dataImplementationOf(type) } else emptySet()
        val isPeerOfOthers = implementations.size > 1
        val isProven = when {
            visibleTypes.size > 1 -> true
            namesake != null -> !type.isModel()
            else -> isAboutOnly(type) && !isNameUpToKtlint(type)
        }
        // ktlint checks for PascalCase, and first.
        val isMisnamed = type != namesake && isProven && !isPeerOfOthers && PASCAL_CASE.matches(baseName)
        return FileOwner(setOf(type), implementations, if (isMisnamed) FileOwner.Misnamed(type, namesake) else null)
    }

    /** Whether [type], the only visible one, is no model, and all else that other files can see is functions with it in their signature. */
    private fun isAboutOnly(type: KtClassOrObject): Boolean {
        val others = declarations.filterIsInstance<KtNamedDeclaration>().filter { it.isVisible() && it != type }
        return !type.isModel() && others.isNotEmpty() &&
            others.all { it is KtNamedFunction && it in functions && type in analyzed(it) { classesInCallable(it) } }
    }

    /**
     * ktlint 1.8.0 compares the name of the file with the only visible class when each visible function has the name of that class
     * in the text of its receiver, or else of its declared return type. Otherwise it checks only for PascalCase.
     */
    private fun isNameUpToKtlint(type: KtClassOrObject): Boolean = type is KtClass && functions.all { function ->
        (function.receiverTypeReference ?: function.typeReference)?.text?.contains(type.name.orEmpty()) == true
    }

    /** A composable that returns a value, such as `rememberState()`, is no screen. */
    private fun onlyComposable(): KtNamedFunction? = composables.singleOrNull()?.takeIf { function ->
        val visible = visibleDeclarations().filter { roles[it] != ERROR_TEMPLATE }
        visible == listOf(function) && roles[function] == COMPOSABLE && function.hasBlockBody() && !function.hasDeclaredReturnType()
    }

    private fun ownerByRelation(): KtClassOrObject? {
        if (visibleTypes.any { roles[it] == UNKNOWN }) return null
        if (visibleTypes.size == 1) return visibleTypes.single()

        val contracts = interfaces().filter { contract -> implementationsOf(contract).any { !it.hasModifier(KtTokens.ABSTRACT_KEYWORD) } }
        val regular = visibleTypes.filter { !it.isModel() }
        val candidate = when {
            contracts.isNotEmpty() -> contracts.singleOrNull()
            else -> regular.singleOrNull() ?: regular.singleOrNull { it.isUseCase() }
        }
        val isRegularClass = candidate is KtClass && (contracts.isNotEmpty() || !candidate.isInterface())
        return candidate?.takeIf { isRegularClass && supportsAll(it, mayBeRegular = contracts.isEmpty() && regular.size > 1) }
    }

    /** Whether every other visible type is there for [owner]: its signatures need the type, and it is no subtype of that. */
    private fun supportsAll(owner: KtClassOrObject, mayBeRegular: Boolean): Boolean {
        val implementations = if (owner.isInterface()) implementationsOf(owner) else emptySet()
        val others = visibleTypes.toSet() - owner - implementations
        val group = implementations + owner
        return others.all { mayBeRegular || it.isModel() } &&
            typesNeededBy(group).containsAll(others) &&
            others.none { other -> group.any { other in supertypesOf(it) } || owner in supertypesOf(other) }
    }

    private fun interfaces(): List<KtClass> =
        visibleTypes.filterIsInstance<KtClass>().filter { it.isInterface() && !it.isModel() && roles[it] != UNKNOWN }

    private fun implementationsOf(contract: KtClassOrObject): Set<KtClassOrObject> =
        classes.filter { !it.isInterface() && !it.isModel() && contract in supertypesOf(it) }.toSet()

    /** A data class or data object can be the implementation too, when it is the only one. More of them are equal types. */
    private fun dataImplementationOf(contract: KtClassOrObject): Set<KtClassOrObject> =
        if (contract.isModel()) {
            emptySet()
        } else {
            setOfNotNull(
                classes.filter {
                    contract in supertypesOf(it)
                }.singleOrNull { it.isDataType() },
            )
        }

    /** Those in this file, also indirect ones. */
    private fun supertypesOf(type: KtClassOrObject): Set<KtClassOrObject> = supertypes.getOrPut(type) {
        if (type.superTypeListEntries.isEmpty()) {
            emptySet()
        } else {
            analyzed(type) { (type.symbol as? KaClassSymbol)?.defaultType?.allSupertypes.orEmpty().mapNotNull { classOf(it) }.toSet() }
        }
    }

    /** The types of this file in the signatures of [owners], and in the signatures of those types. */
    private fun typesNeededBy(owners: Set<KtClassOrObject>): Set<KtClassOrObject> {
        val found = mutableSetOf<KtClassOrObject>()
        val open = ArrayDeque(owners)
        while (open.isNotEmpty()) open += signatureTypes(open.removeFirst()).filter { found.add(it) }
        return found
    }

    private fun signatureTypes(type: KtClassOrObject): Set<KtClassOrObject> = analyzed(type) { classesInSignature(type).toSet() }

    /** Nested types belong to the signature of [type], and so do the bounds of its type parameters. */
    private fun KaSession.classesInSignature(type: KtClassOrObject): List<KtClassOrObject> {
        val symbol = type.symbol as? KaClassSymbol
        val parameters = type.primaryConstructorParameters.map { it.symbol.returnType }
        val own = (parameters + symbol?.superTypes.orEmpty() + boundsOf(type)).flatMap { classesIn(it) }
        return own + type.declarations.flatMap { member ->
            if (member is KtClassOrObject) classesInSignature(member) else classesInCallable(member)
        }
    }

    private fun KaSession.classesInCallable(declaration: KtDeclaration): List<KtClassOrObject> {
        val symbol = declaration.symbol as? KaCallableSymbol ?: return emptyList()
        val parameters = (symbol as? KaFunctionSymbol)?.valueParameters.orEmpty().map { it.returnType }
        val types = listOfNotNull(symbol.returnType, symbol.receiverParameter?.returnType) + parameters + boundsOf(declaration)
        return types.flatMap { classesIn(it) }
    }

    private fun KaSession.boundsOf(declaration: KtDeclaration): List<KaType> =
        (declaration as? KtTypeParameterListOwner)?.boundsByTypeParameter?.values.orEmpty().flatten().map { it.type }

    private fun KaSession.classesIn(type: KaType): List<KtClassOrObject> {
        val expanded = type.fullyExpandedType as? KaClassType ?: return emptyList()
        val arguments = expanded.qualifiers.flatMap { it.typeArguments }.mapNotNull { (it as? KaTypeArgumentWithVariance)?.type }
        // A nested type stands for the one around it.
        val around = generateSequence(expanded.symbol.psi) { it.parent }.filterIsInstance<KtClassOrObject>().find { it in classes }
        return listOfNotNull(around) + arguments.flatMap { classesIn(it) }
    }

    private fun classOf(type: KaType): KtClassOrObject? =
        ((type as? KaClassType)?.symbol?.psi as? KtClassOrObject)?.takeIf { it in classes }

    private fun KtClassOrObject.isUseCase(): Boolean =
        ClassContracts.of(this).interfaces.any { it.qualifiedName?.let(useCases::matches) == true }

    private companion object {
        val FOR_PREVIEWS = setOf(PREVIEW, PREVIEW_HELPER)

        /** As in ktlint's `filename`, which also ignores diacritics. */
        val PASCAL_CASE = Regex("""\p{Lu}[\p{L}\d]*""")
    }
}

/** Whether other files can see it, the way ktlint's `filename` reads it. */
internal fun KtNamedDeclaration.isVisible(): Boolean = !hasModifier(KtTokens.PRIVATE_KEYWORD)

/** Whether Kotlin exports it to Swift. */
internal fun KtNamedDeclaration.isPublic(): Boolean = FunctionBand.of(this) == FunctionBand.PUBLIC

/** Whether the file exports a function or a property, which Swift reaches through a class with the name of the file. */
internal fun KtFile.hasPublicCallable(): Boolean =
    declarations.any { (it is KtNamedFunction || it is KtProperty) && (it as KtNamedDeclaration).isPublic() }

/** Whether the file has a function or a property that other files can see. */
internal fun KtFile.hasVisibleCallable(): Boolean =
    declarations.any { (it is KtNamedFunction || it is KtProperty) && (it as KtNamedDeclaration).isVisible() }

private fun KtClassOrObject.isInterface(): Boolean = this is KtClass && isInterface()

private fun KtClassOrObject.isDataType(): Boolean = hasModifier(KtTokens.DATA_KEYWORD)

/** A type that holds data for another one, or lists its cases: a data, value, enum or sealed class, or a data object. */
private fun KtClassOrObject.isModel(): Boolean = when (this) {
    is KtClass -> isData() || isValue() || isInline() || isEnum() || isSealed()
    is KtObjectDeclaration -> hasModifier(KtTokens.DATA_KEYWORD)
    else -> false
}
