package app.futured.lint.detekt

import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtClassInitializer
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.psiUtil.containingClassOrObject

/** What the properties and `init` blocks of a class run when it is created. */
internal class Initialization(
    private val arrangement: Arrangement,
) {
    /** Whether the nested type [member] stands between two parts of the state that run from top to bottom. */
    fun isSplitBy(member: Member): Boolean {
        val (above, below) = arrangement.early.partition { it.isBefore(member) }
        return above.any { it.first.initializes() } && below.any { it.first.initializes() }
    }

    /** Whether [late] runs after a part of the state that a function separates from it. */
    fun isSplitAt(late: Member): Boolean =
        late.first.initializes() && arrangement.early.any { it.first.initializes() }

    /** Whether any of [declarations] runs something, so that their order matters. */
    fun isIn(declarations: List<KtDeclaration>): Boolean = declarations.any { it.initializes() }

    /** A property without a value of its own, such as a computed or abstract one, runs nothing when the class is created. */
    private fun KtDeclaration.initializes(): Boolean = when (this) {
        is KtProperty -> hasInitializer() || hasDelegate() || (getter == null && !isDeclaredOnly())
        else -> this is KtClassInitializer
    }

    private fun KtProperty.isDeclaredOnly() =
        WITHOUT_VALUE.any { hasModifier(it) } || (containingClassOrObject as? KtClass)?.isInterface() == true

    private companion object {
        val WITHOUT_VALUE = listOf(KtTokens.ABSTRACT_KEYWORD, KtTokens.LATEINIT_KEYWORD, KtTokens.EXTERNAL_KEYWORD)
    }
}

/**
 * Whether this is an extension property that only computes, such as `val State.isActive get() = this is State.Saving`.
 * It holds no state and works like a function, so it may stand next to the one that uses it. The syntax alone tells.
 */
internal fun KtDeclaration.isExtensionGetter(): Boolean =
    this is KtProperty && receiverTypeReference != null && getter != null && !hasInitializer() && !hasDelegate()
