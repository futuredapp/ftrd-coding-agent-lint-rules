package app.futured.lint.detekt

import app.futured.lint.detekt.layout.DeclarationRole
import app.futured.lint.detekt.layout.analyzed
import com.intellij.psi.PsiElement
import org.jetbrains.kotlin.idea.references.KtReference
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtSimpleNameExpression
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import org.jetbrains.kotlin.psi.psiUtil.parents

/**
 * The internal and private declarations of [file] that only its previews use, directly or through each other.
 *
 * The references tell who uses what. The [main] declaration, one with the name of the file, and an operator are none:
 * an operator can have users without its name.
 *
 * Known gap: production code in another file may use an internal one.
 */
internal class PreviewHelpers(
    file: KtFile,
    private val roles: Map<KtDeclaration, DeclarationRole>,
    main: Set<KtDeclaration>,
    baseName: String,
) {
    /** Those that every user proves. */
    val certain: Set<KtDeclaration>

    /** Those where a reference or an annotation does not resolve, so nobody can tell. */
    val possible: Set<KtDeclaration>

    private val declarations = file.declarations

    init {
        val candidates = declarations.filterIsInstance<KtNamedDeclaration>().filter { declaration ->
            (declaration.hasModifier(KtTokens.PRIVATE_KEYWORD) || declaration.hasModifier(KtTokens.INTERNAL_KEYWORD)) &&
                !declaration.hasModifier(KtTokens.OPERATOR_KEYWORD) && declaration !in main &&
                declaration.name?.replaceFirstChar(Char::uppercaseChar) != baseName &&
                roles[declaration] !in setOf(DeclarationRole.PREVIEW, DeclarationRole.UNKNOWN)
        }
        val previews = declarations.filter { roles[it] == DeclarationRole.PREVIEW }.toSet()
        val maybePreviews = previews + declarations.filter { roles[it] == DeclarationRole.UNKNOWN }
        val uses = if (maybePreviews.isEmpty() || candidates.isEmpty()) emptyList() else usesOf(candidates)

        certain = usedOnlyBy(previews, uses.groupBy { it.used }) { it.isResolved }
        val resolved = uses.groupBy { it.used }.mapValues { (_, found) ->
            // One that does not resolve may be a use of something else.
            found.filter { it.isResolved || it.user in maybePreviews || it.user in candidates }
        }
        possible = usedOnlyBy(maybePreviews, resolved) { true } - certain
    }

    /** The largest set in which each has only users from [previews] and the set, and some way from [previews] that [counts]. */
    private fun usedOnlyBy(
        previews: Set<KtDeclaration>,
        uses: Map<KtDeclaration, List<Use>>,
        counts: (Use) -> Boolean,
    ): Set<KtDeclaration> {
        var helpers = uses.keys
        while (true) {
            val closed = helpers.filter { helper -> uses.getValue(helper).all { it.user in previews || it.user in helpers } }.toSet()
            val reached = mutableSetOf<KtDeclaration>()
            do {
                val next = closed.filter { helper ->
                    helper !in reached && uses.getValue(helper).any { counts(it) && (it.user in previews || it.user in reached) }
                }
            } while (reached.addAll(next))
            if (reached == helpers) return reached
            helpers = reached
        }
    }

    private fun usesOf(candidates: List<KtNamedDeclaration>): List<Use> {
        val byName = candidates.groupBy { it.name }
        return declarations.flatMap { user ->
            user.collectDescendantsOfType<KtSimpleNameExpression> { it.getReferencedName() in byName }.flatMap { reference ->
                val targets = targetsOf(reference)
                if (targets.isEmpty()) {
                    byName.getValue(reference.getReferencedName()).map { Use(it, user, isResolved = false) }
                } else {
                    targets.mapNotNull { target -> target?.let { (sequenceOf(it) + it.parents).find { parent -> parent in candidates } } }
                        .map { Use(it as KtDeclaration, user, isResolved = true) }
                }
            }
        }.filter { it.used != it.user }
    }

    /** Empty when the reference does not resolve. */
    private fun targetsOf(reference: KtSimpleNameExpression): List<PsiElement?> = analyzed(reference) {
        reference.references.filterIsInstance<KtReference>().flatMap { it.resolveToSymbols() }.map { it.psi }
    }

    private class Use(
        val used: KtDeclaration,
        val user: KtDeclaration,
        /** Else only the name is the same. */
        val isResolved: Boolean,
    )
}
