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
    /** Whether [member] stands between two parts of the state that run from top to bottom. */
    fun isSplitBy(member: Member): Boolean {
        val (late, early) = arrangement.inPlace.map { it.first }.filter { it.isState() }
            .partition { member.isBefore(checkNotNull(arrangement.members.find { other -> other.first == it })) }
        return late.any { it.initializes() } && early.any { it.initializes() }
    }

    /** Whether any of [declarations] runs something, so that their order matters. */
    fun isIn(declarations: List<KtDeclaration>): Boolean = declarations.any { it.initializes() }

    fun below(member: Member): List<Member> =
        arrangement.inPlace.filter { it.section == Section.INITIALIZATION && member.isBefore(it) }

    private fun KtDeclaration.isState() = this is KtProperty || this is KtClassInitializer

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
