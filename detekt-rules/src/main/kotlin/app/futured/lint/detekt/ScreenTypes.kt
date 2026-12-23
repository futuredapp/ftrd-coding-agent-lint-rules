package app.futured.lint.detekt

import org.jetbrains.kotlin.analysis.api.KaExperimentalApi
import org.jetbrains.kotlin.analysis.api.KaSession
import org.jetbrains.kotlin.analysis.api.types.KaClassType
import org.jetbrains.kotlin.analysis.api.types.KaFunctionType
import org.jetbrains.kotlin.analysis.api.types.KaType
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.psi.KtNamedFunction

internal val COMPOSABLE = ClassId.fromString("androidx/compose/runtime/Composable")

@OptIn(KaExperimentalApi::class)
internal fun KaSession.inputTypesOf(function: KtNamedFunction): List<KaType> {
    val symbol = function.symbol
    return symbol.valueParameters.map { it.returnType } +
        listOfNotNull(symbol.receiverParameter?.returnType) +
        symbol.contextParameters.map { it.returnType } +
        symbol.typeParameters.flatMap { it.upperBounds }
}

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

internal fun KaSession.classIdOf(type: KaType): ClassId? = type.expandedSymbol?.classId

internal fun KaSession.isComposable(function: KtNamedFunction): Boolean =
    function.annotationEntries.any { annotationIdOf(it) == COMPOSABLE }
