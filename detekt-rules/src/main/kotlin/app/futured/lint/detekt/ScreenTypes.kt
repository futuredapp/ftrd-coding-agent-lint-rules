package app.futured.lint.detekt

import org.jetbrains.kotlin.analysis.api.KaSession
import org.jetbrains.kotlin.analysis.api.types.KaClassType
import org.jetbrains.kotlin.analysis.api.types.KaFunctionType
import org.jetbrains.kotlin.analysis.api.types.KaType
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtNamedFunction

internal val COMPOSABLE = ClassId.fromString("androidx/compose/runtime/Composable")

/** The type and every type inside it, such as `CheckoutScreen` in `List<CheckoutScreen>`. */
internal fun KaSession.partsOf(type: KaType, withFunctionTypes: Boolean = true): List<KaType> {
    val expanded = type.fullyExpandedType
    if (expanded is KaFunctionType && !withFunctionTypes) return emptyList()
    val arguments = (expanded as? KaClassType)?.typeArguments.orEmpty().mapNotNull { it.type }
    return listOf(expanded) + arguments.flatMap { partsOf(it, withFunctionTypes) }
}

internal fun KaType.withSupertypes(session: KaSession): List<KaType> = with(session) {
    listOf(fullyExpandedType) + allSupertypes
}

internal fun KaSession.supertypesOf(klass: KtClassOrObject): List<KaType> =
    klass.superTypeListEntries.mapNotNull { it.typeReference?.type }.flatMap { it.withSupertypes(this) }

internal fun KaSession.classIdOf(type: KaType): ClassId? = type.expandedSymbol?.classId

internal fun KaSession.isComposable(function: KtNamedFunction): Boolean =
    function.annotationEntries.any { annotationIdOf(it) == COMPOSABLE }
