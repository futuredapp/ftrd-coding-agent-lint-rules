package app.futured.lint.detekt.layout

import com.intellij.psi.PsiComment
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.impl.source.tree.LeafPsiElement
import org.jetbrains.kotlin.analysis.api.KaSession
import org.jetbrains.kotlin.analysis.api.analyze
import org.jetbrains.kotlin.analysis.api.types.KaClassType
import org.jetbrains.kotlin.analysis.api.types.KaDefinitelyNotNullType
import org.jetbrains.kotlin.analysis.api.types.KaType
import org.jetbrains.kotlin.analysis.api.types.KaTypeArgumentWithVariance
import org.jetbrains.kotlin.analysis.api.types.KaTypeParameterType
import org.jetbrains.kotlin.analysis.api.types.KaTypeProjection
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtTypeReference
import org.jetbrains.kotlin.psi.KtUserType
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import org.jetbrains.kotlin.psi.psiUtil.getParentOfType

/**
 * Functions with an equal key are overloads: they have the same name and the same receiver type.
 * `String` and `kotlin.String` are the same type, and so are a type alias and what it stands for,
 * and the `List<T>` and `List<R>` of two functions that only name their type parameter differently.
 * When a part of the receiver or of its bounds does not resolve, the key has the code of all of them instead, without comments.
 *
 * It is for comparison only. Findings and messages use [label] and [callableName], which stay as the code writes them.
 */
internal val KtNamedFunction.overloadKey: String
    get() {
        val receiver = receiverTypeReference ?: return name.orEmpty()
        val generics = Generics(this, receiver)
        val type = analyzed(this) { generics.keyOf { reference, numbers -> TypeText(numbers).run { of(reference.type) } } }
        return if (type != null) "type $type.$name" else "text ${generics.keyOf { reference, numbers -> reference.code(numbers) }}.$name"
    }

/** Deprecated for an endpoint with a context parameter, which the Kotlin 2.0 language version of this module can't call. */
internal inline fun <R> analyzed(element: KtElement, action: KaSession.() -> R): R = analyze(element, action)

/** The type parameters of [function] that its [receiver] needs, itself or in a bound, with their bounds. */
private class Generics(
    function: KtNamedFunction,
    private val receiver: KtTypeReference,
) {
    private val bounds: Map<String, List<KtTypeReference>> = function.typeParameters.associate { parameter ->
        val constraints = function.typeConstraints.filter { it.subjectTypeParameterName?.getReferencedName() == parameter.name }
        parameter.name.orEmpty() to listOfNotNull(parameter.extendsBound) + constraints.mapNotNull { it.boundTypeReference }
    }
    private val used: List<String> = buildList {
        val open = ArrayDeque(listOf(receiver))
        while (open.isNotEmpty()) {
            val names = open.removeFirst().simpleNames().map { it.getReferencedName() }
            names.filter { it in bounds && it !in this }.distinct().forEach {
                add(it)
                open += bounds.getValue(it)
            }
        }
    }

    /**
     * The receiver and the bounds in one text, where [write] puts the number of a type parameter for its name, or returns null.
     * The first in the alphabet of all ways to number them, so neither the names nor the order in the code make a difference.
     */
    fun keyOf(write: (KtTypeReference, Map<String, Int>) -> String?): String? {
        val orders = if (used.size <= MAX_PERMUTED) used.permutations() else listOf(used)
        return orders.map { order ->
            val numbers = order.withIndex().associate { (index, name) -> name to index }
            val written = order.map { name -> bounds.getValue(name).map { write(it, numbers) } }
            val parameters = written.map { (it - NO_BOUND).filterNotNull().sorted().joinToString("&") }
            write(receiver, numbers)?.takeIf { written.flatten().none { bound -> bound == null } }
                ?.let { (listOf(it) + parameters).joinToString(" | ") }
        }.takeIf { null !in it }?.filterNotNull()?.min()
    }

    private fun List<String>.permutations(): List<List<String>> =
        if (isEmpty()) listOf(emptyList()) else flatMap { first -> (this - first).permutations().map { listOf(first) + it } }

    private companion object {
        const val MAX_PERMUTED = 5
        const val NO_BOUND = "kotlin/Any<>?"
    }
}

/** The names in this type that can stand for a type parameter. In `Page.T` that is `Page`. */
private fun KtTypeReference.simpleNames(): List<KtNameReferenceExpression> =
    collectDescendantsOfType<KtUserType>().filter {
        it.qualifier == null
    }.mapNotNull { it.referenceExpression as? KtNameReferenceExpression }

/** The code of this type without comments and blanks, with the [numbers] of the type parameters. */
private fun KtTypeReference.code(numbers: Map<String, Int>): String {
    val parameters = simpleNames().mapNotNull { name -> numbers[name.getReferencedName()]?.let { name.textRange to "#$it" } }.toMap()
    return collectDescendantsOfType<LeafPsiElement>()
        .filter { it !is PsiWhiteSpace && it !is PsiComment && it.getParentOfType<PsiComment>(strict = true) == null }
        .joinToString(" ") { parameters[it.textRange] ?: it.text }
}

/** Writes a resolved type in one form, with the [numbers] of the type parameters. */
private class TypeText(
    private val numbers: Map<String, Int>,
) {
    /** Null when a part of [type] does not resolve. */
    fun KaSession.of(type: KaType): String? {
        val expanded = type.fullyExpandedType
        val text = when (expanded) {
            is KaClassType -> ofClass(expanded)
            is KaTypeParameterType -> expanded.name.asString().let { name -> numbers[name]?.let { "#$it" } ?: name }
            is KaDefinitelyNotNullType -> of(expanded.original)?.let { "$it & Any" }
            else -> null
        }
        return if (expanded.isMarkedNullable) text?.let { "$it?" } else text
    }

    private fun KaSession.ofClass(type: KaClassType): String? {
        val arguments = type.qualifiers.flatMap { it.typeArguments }.map { ofArgument(it) }
        return if (null in arguments) null else type.classId.asString() + arguments.joinToString(prefix = "<", postfix = ">")
    }

    private fun KaSession.ofArgument(argument: KaTypeProjection): String? =
        if (argument is KaTypeArgumentWithVariance) of(argument.type)?.let { "${argument.variance.label} $it" } else "*"
}
