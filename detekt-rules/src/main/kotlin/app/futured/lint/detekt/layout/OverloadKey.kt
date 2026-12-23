package app.futured.lint.detekt.layout

import org.jetbrains.kotlin.analysis.api.KaSession
import org.jetbrains.kotlin.analysis.api.analyze
import org.jetbrains.kotlin.analysis.api.types.KaClassType
import org.jetbrains.kotlin.analysis.api.types.KaDefinitelyNotNullType
import org.jetbrains.kotlin.analysis.api.types.KaType
import org.jetbrains.kotlin.analysis.api.types.KaTypeArgumentWithVariance
import org.jetbrains.kotlin.analysis.api.types.KaTypeParameterType
import org.jetbrains.kotlin.analysis.api.types.KaTypeProjection
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtNamedFunction

/**
 * Functions with an equal key are overloads: they have the same name and the same receiver type.
 * `String` and `kotlin.String` are the same type, and so are a type alias and what it stands for,
 * and the `List<T>` and `List<R>` of two functions that only name their type parameter differently.
 * A receiver that does not resolve is compared by its text.
 *
 * It is for comparison only. Findings and messages use [label] and [callableName], which stay as the code writes them.
 */
internal val KtNamedFunction.overloadKey: String
    get() {
        val receiver = receiverTypeReference ?: return name.orEmpty()
        val type = analyzed(this) { ReceiverType(this@overloadKey).run { keyOf(receiver.type) } }
        return if (type == null) "text ${receiver.text.filterNot { it.isWhitespace() }}.$name" else "type $type.$name"
    }

/** Deprecated for an endpoint with a context parameter, which the Kotlin 2.0 language version of this module can't call. */
internal inline fun <R> analyzed(element: KtElement, action: KaSession.() -> R): R = analyze(element, action)

/** Writes the receiver type of [function] in one form. */
private class ReceiverType(
    function: KtNamedFunction,
) {
    private val ownTypeParameters = function.typeParameters.mapNotNull { it.name }
    private val numbers = mutableMapOf<String, Int>()

    /** Null when a part of [type] does not resolve. */
    fun KaSession.keyOf(type: KaType): String? {
        val expanded = type.fullyExpandedType
        val key = when (expanded) {
            is KaClassType -> classKey(expanded)
            is KaTypeParameterType -> parameterKey(expanded)
            is KaDefinitelyNotNullType -> keyOf(expanded.original)?.let { "$it & Any" }
            else -> null
        }
        return if (expanded.isMarkedNullable) key?.let { "$it?" } else key
    }

    private fun KaSession.classKey(type: KaClassType): String? =
        type.qualifiers.flatMap { it.typeArguments }.map { argumentKey(it) }.joinOrNull()?.let { type.classId.asString() + it }

    private fun KaSession.argumentKey(argument: KaTypeProjection): String? =
        if (argument is KaTypeArgumentWithVariance) keyOf(argument.type)?.let { "${argument.variance.label} $it" } else "*"

    /** A type parameter of the function is known by its position and its bounds, one of the class by its name. */
    private fun KaSession.parameterKey(type: KaTypeParameterType): String? {
        val name = type.name.asString()
        if (name !in ownTypeParameters) return name
        numbers[name]?.let { return "#$it" }
        // The number comes first, because a bound can use its own parameter, as in `T : Comparable<T>`.
        val number = numbers.size.also { numbers[name] = it }
        return type.symbol.upperBounds.map { keyOf(it) }.joinOrNull()?.let { "#$number$it" }
    }

    private fun List<String?>.joinOrNull(): String? = if (null in this) null else joinToString(prefix = "<", postfix = ">")
}
