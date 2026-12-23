package app.futured.lint.detekt

import org.jetbrains.kotlin.analysis.api.KaSession
import org.jetbrains.kotlin.analysis.api.types.KaErrorType
import org.jetbrains.kotlin.analysis.api.types.KaFunctionType
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.psi.KtAnnotationEntry
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtTypeAlias
import org.jetbrains.kotlin.psi.KtTypeReference
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType

/** What a composable that takes a contract is to that contract. */
internal enum class EntryPointRole { ENTRY_POINT, UNCLEAR, OTHER }

/** Tells the entry point of a contract from its children, its hosts and its scaffolds. */
internal class ScreenEntryPoints(
    private val contracts: ScreenContracts,
    private val testDoubles: ScreenTestDoubles,
) {

    fun KaSession.entryPointRole(function: KtNamedFunction, contract: ScreenContract): EntryPointRole = with(contracts) {
        val links = linksOf(function)
        return when {
            function.isLocal || testDoubles.run { isTestDouble(function, contract) } -> EntryPointRole.OTHER
            !links.isComplete || function.symbol.returnType is KaErrorType || hasUnresolvedAnnotation(function) -> EntryPointRole.UNCLEAR
            // A host of several screens.
            links.single == null -> EntryPointRole.UNCLEAR
            function.isPrivate() || returnsValue(function) || function.valueParameters.any { isSlot(it) } -> EntryPointRole.OTHER
            // A list, a state or an implementation of the contract, which a pager or a child takes.
            function.valueParameters.none { isContractItself(it, contract) } -> EntryPointRole.UNCLEAR
            !function.isPlain() -> EntryPointRole.UNCLEAR
            function.valueParameters.all { isContractItself(it, contract) || isOptionalForCaller(it, contract) } ->
                EntryPointRole.ENTRY_POINT
            else -> EntryPointRole.UNCLEAR
        }
    }

    private fun KaSession.returnsValue(function: KtNamedFunction): Boolean =
        function.symbol.returnType.let { !it.isUnitType || it.isNullable }

    /** A missing annotation may be a preview, and on a type inside the signature it may mark a slot. */
    private fun KaSession.hasUnresolvedAnnotation(function: KtNamedFunction): Boolean {
        val types = function.valueParameters.map { it.typeReference } + function.receiverTypeReference + function.typeReference
        return testDoubles.run { hasUnresolvedAnnotation(function) } ||
            types.filterNotNull().any { type -> annotationsIn(type).any { annotationIdOf(it) == null } }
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
        partsOf(parameter.symbol.returnType).any { COMPOSABLE in it.annotations } ||
            parameter.typeReference?.let { annotationsIn(it) }.orEmpty().any { annotationIdOf(it) == COMPOSABLE }

    /** The annotations anywhere in [type]. One in a type alias is on the alias, not on the type it stands for. */
    private fun KaSession.annotationsIn(type: KtTypeReference): List<KtAnnotationEntry> {
        val aliased = type.collectDescendantsOfType<KtTypeReference>()
            .mapNotNull { (it.type.abbreviation?.symbol?.psi as? KtTypeAlias)?.getTypeReference() }
        return type.collectDescendantsOfType<KtAnnotationEntry>() + aliased.flatMap { annotationsIn(it) }
    }

    private companion object {
        val MODIFIER = ClassId.fromString("androidx/compose/ui/Modifier")
    }
}
