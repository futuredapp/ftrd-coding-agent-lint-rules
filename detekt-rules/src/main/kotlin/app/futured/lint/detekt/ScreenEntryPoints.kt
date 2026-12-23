package app.futured.lint.detekt

import org.jetbrains.kotlin.analysis.api.KaSession
import org.jetbrains.kotlin.analysis.api.types.KaErrorType
import org.jetbrains.kotlin.analysis.api.types.KaFunctionType
import org.jetbrains.kotlin.idea.references.KtReference
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.psi.KtAnnotationEntry
import org.jetbrains.kotlin.psi.KtCallableDeclaration
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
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
            // A host. It may call the other composables, which makes them its children.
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

    /**
     * Whether something that takes [contract], or a more specific one, calls [candidate] and so is its parent.
     * What [candidate] calls itself is its child, also when it calls back. A preview or a test double only shows it.
     */
    fun KaSession.isChild(candidate: KtNamedFunction, contract: ScreenContract, compilation: ScreenCompilation): Boolean {
        val callSites = compilation.namesOf(candidate).filter { candidate in declarationsOf(it) }.map { it.enclosingCallables() }
        if (callSites.none { callers -> callers.any { isParent(it, contract) } }) return false
        val children = mutableSetOf<KtDeclaration>(candidate)
        val open = ArrayDeque(children)
        while (open.isNotEmpty()) {
            val called = open.removeFirst().collectDescendantsOfType<KtNameReferenceExpression>().flatMap { declarationsOf(it) }
            open.addAll(called.filter { isParent(it, contract) && children.add(it) })
        }
        return callSites.any { callers -> callers.none { it in children } && callers.any { isParent(it, contract) } }
    }

    /** A composable, or a property, a default or a result that is a lambda, with the contract as its input. A missing type may be one. */
    private fun KaSession.isParent(declaration: KtCallableDeclaration, contract: ScreenContract): Boolean {
        val lambda = declaration.returnType.fullyExpandedType as? KaFunctionType
        val lambdaInputs = lambda?.run { parameterTypes + listOfNotNull(receiverType) + contextParameterTypes }.orEmpty()
        val inputs = if (declaration is KtNamedFunction && isComposable(declaration)) inputTypesOf(declaration) else emptyList()
        val takesContract = (inputs + lambdaInputs)
            .flatMap { partsOf(it, withFunctionTypes = false) }
            .flatMap { it.withSupertypes(this) }
            .any { it is KaErrorType || classIdOf(it) == contract.id }
        return takesContract && !testDoubles.run { isTestDouble(declaration, contract) }
    }

    private fun KaSession.declarationsOf(name: KtNameReferenceExpression): List<KtCallableDeclaration> =
        name.references.filterIsInstance<KtReference>().flatMap { it.resolveToSymbols() }.mapNotNull { it.psi as? KtCallableDeclaration }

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
