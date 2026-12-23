package app.futured.lint.detekt

import app.futured.lint.detekt.layout.overloadKey
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction

/** Tells which of the [functions] of a class are overloads of each other. `String.map()` is none of `Int.map()`. */
internal class Overloads(
    functions: List<KtNamedFunction>,
) {
    /** Only for a name that comes more than once, because a key may need the types. */
    private val keys: Map<KtNamedFunction, String> by lazy(LazyThreadSafetyMode.NONE) {
        functions.groupBy { it.name }.values.filter { it.size > 1 }.flatten().associateWith { it.overloadKey }
    }

    /** Equal for overloads. Null for what is no function. */
    fun keyOf(declaration: KtDeclaration): String? = (declaration as? KtNamedFunction)?.let { keys[it] ?: it.name }

    fun keysOf(declarations: Collection<KtDeclaration>): Set<String> = declarations.mapNotNull { keyOf(it) }.toSet()
}
