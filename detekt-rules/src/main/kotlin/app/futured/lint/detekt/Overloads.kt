package app.futured.lint.detekt

import app.futured.lint.detekt.layout.FunctionBand
import app.futured.lint.detekt.layout.FunctionBlock
import app.futured.lint.detekt.layout.FunctionOrder
import app.futured.lint.detekt.layout.OverloadPlace
import app.futured.lint.detekt.layout.SeparatedOverload
import app.futured.lint.detekt.layout.overloadKey
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction

/**
 * Tells which of the [functions] of a class are overloads of each other, and where they join. `String.map()` is none of `Int.map()`.
 * Unless the rule [checks][LayoutChecks.overloads] them, no function has an overload here.
 */
internal class Overloads(
    functions: List<KtNamedFunction>,
    private val order: FunctionOrder,
    private val checks: LayoutChecks,
    private val bandOf: (KtNamedFunction) -> FunctionBand?,
) {
    /** Only for a name that comes more than once, because a key may need the types. */
    private val keys: Map<KtNamedFunction, String> by lazy(LazyThreadSafetyMode.NONE) {
        functions.groupBy { it.name }.values.filter { it.size > 1 }.flatten().associateWith { it.overloadKey }
    }

    private val isChecked get() = checks.overloads

    /**
     * Equal for overloads that belong together. Null for what is no function.
     * Overloads of another visibility don't, and without an order of the functions their section does not tell them apart.
     */
    fun keyOf(declaration: KtDeclaration): String? = (declaration as? KtNamedFunction)?.takeIf { isChecked }?.let { function ->
        val key = keys[function] ?: function.name
        if (checks.functionOrder) key else "${bandOf(function)} $key"
    }

    fun keysOf(declarations: Collection<KtDeclaration>): Set<String> = declarations.mapNotNull { keyOf(it) }.toSet()

    /** See [FunctionOrder.separatedOverloads]. */
    fun separatedIn(blocks: List<FunctionBlock>): List<SeparatedOverload> = if (isChecked) order.separatedOverloads(blocks) else emptyList()

    /** See [FunctionOrder.placeIn]. */
    fun placeIn(blocks: List<FunctionBlock>, block: FunctionBlock): OverloadPlace? = if (isChecked) order.placeIn(blocks, block) else null

    /** See [FunctionOrder.placeOutside]. */
    fun placeOutside(blocks: List<FunctionBlock>, function: KtNamedFunction): OverloadPlace? =
        if (isChecked) order.placeOutside(blocks, function) else null
}
