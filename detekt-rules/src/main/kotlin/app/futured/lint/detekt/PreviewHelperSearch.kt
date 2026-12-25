package app.futured.lint.detekt

import app.futured.lint.detekt.layout.DeclarationRole
import app.futured.lint.detekt.layout.FileOwnerFinder
import app.futured.lint.detekt.layout.UseCaseContracts
import app.futured.lint.detekt.layout.analyzed
import com.intellij.psi.PsiElement
import org.jetbrains.kotlin.idea.references.KtReference
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtImportDirective
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtSimpleNameExpression
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import org.jetbrains.kotlin.psi.psiUtil.parentsWithSelf

/**
 * Finds the [PreviewHelpers] of [files]. When they are not a [whole][isWhole] compilation, others may use an internal declaration.
 *
 * It reads each file once and compares names. That leaves the declarations with a way from a preview to them.
 * Only for those it resolves who really uses them.
 *
 * A main declaration is no helper, so what it uses is production code, see [isMain].
 */
internal class PreviewHelperSearch(
    private val files: List<KtFile>,
    private val useCases: UseCaseContracts,
    private val isWhole: Boolean = true,
) {
    private val roles = mutableMapOf<KtDeclaration, DeclarationRole>()
    private val mainDeclarations = mutableMapOf<KtFile, Set<KtDeclaration>>()
    private val targets = mutableMapOf<KtSimpleNameExpression, List<PsiElement?>>()

    /** By name only. */
    private val mentions: List<Mention> = mentions()

    fun find(): PreviewHelpers {
        val byUser = mentions.groupBy { it.user }
        val byUsed = mentions.groupBy { it.used }
        val previews = byUser.keys.filter { roleOf(it) == DeclarationRole.PREVIEW }.toSet()
        val maybePreviews = previews + byUser.keys.filter { roleOf(it) == DeclarationRole.UNKNOWN }

        val reached = mutableSetOf<KtDeclaration>()
        val open = ArrayDeque<KtDeclaration>(maybePreviews)
        while (open.isNotEmpty()) {
            val used = byUser[open.removeFirst()].orEmpty().map { it.used }.distinct()
            open += used.filter { it !in reached && isNoOwnThing(it) }.onEach { reached += it }
        }

        val uses = reached.mapNotNull { helper ->
            usesOf(byUsed.getValue(helper)) { it in maybePreviews || it in reached }?.let { helper to it }
        }.toMap()
        val certain = usedOnlyBy(previews, uses.filterKeys { isWhole || !it.isInternal() }) { it.isResolved }
        val optimistic = uses.mapValues { (_, found) ->
            // One that does not resolve may be a use of something else.
            found.filter { it.isResolved || it.user in maybePreviews || it.user in reached }
        }
        return PreviewHelpers(certain, usedOnlyBy(maybePreviews, optimistic) { true } - certain)
    }

    /** Null when production code uses it for certain. That is the common case, so those users come first. */
    private fun usesOf(mentions: List<Mention>, isForPreviews: (KtDeclaration) -> Boolean): List<Use>? {
        val (others, own) = mentions.partition { !isForPreviews(it.user) }
        val uses = others.mapNotNull { mention -> useOf(mention)?.also { if (it.isResolved) return null } }
        return uses + own.mapNotNull { useOf(it) }
    }

    /** Null when the name stands for something else. */
    private fun useOf(mention: Mention): Use? {
        val found = targets.getOrPut(mention.reference) { targetsOf(mention.reference) }
        val isUse = found.isEmpty() || found.any { target -> target != null && isPartOf(target, mention.used) }
        return if (isUse) Use(mention.user, isResolved = found.isNotEmpty()) else null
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

    private fun mentions(): List<Mention> {
        val internal = files.flatMap { it.declarations }.filterIsInstance<KtNamedDeclaration>()
            .filter { canHelp(it) && it.isInternal() }.groupBy { it.name }
        return files.flatMap { file ->
            val private = file.declarations.filterIsInstance<KtNamedDeclaration>().filter { canHelp(it) && !it.isInternal() }
                .groupBy { it.name }
            fun named(name: String): List<KtNamedDeclaration> = internal[name].orEmpty() + private[name].orEmpty()
            val imported = file.importDirectives.flatMap { import -> namesFrom(import, ::named) }.groupBy({ it.first }, { it.second })

            fun candidates(name: String): List<KtNamedDeclaration> = (imported[name].orEmpty() + named(name)).distinct()
            file.declarations.flatMap { user ->
                user.collectDescendantsOfType<KtSimpleNameExpression>().flatMap { reference ->
                    candidates(reference.getReferencedName()).filter { it != user }.map { Mention(it, user, reference) }
                }
            }
        }
    }

    /** The names that [import] gives to a candidate or to a member of one, such as `x` from `import shop.Samples.x`. */
    private fun namesFrom(
        import: KtImportDirective,
        named: (String) -> List<KtNamedDeclaration>,
    ): List<Pair<String, KtNamedDeclaration>> {
        val path = import.importedFqName ?: return emptyList()
        val candidates = path.pathSegments().flatMap { named(it.asString()) }.filter { it.fqName?.let(path::isEqualOrBelow) == true }
        return candidates.flatMap { candidate ->
            val names = if (import.isAllUnder) {
                candidate.collectDescendantsOfType<KtNamedDeclaration>().mapNotNull { it.name }
            } else {
                listOfNotNull(import.importedName?.asString())
            }
            names.map { it to candidate }
        }
    }

    private fun isNoOwnThing(declaration: KtDeclaration): Boolean =
        roleOf(declaration) !in setOf(DeclarationRole.PREVIEW, DeclarationRole.UNKNOWN) && !isMain(declaration)

    /** The one with the name of the file, or the only function that others can see. What else is the main one depends on the helpers. */
    private fun isMain(declaration: KtDeclaration): Boolean {
        val file = declaration.containingKtFile
        val baseName = file.baseName
        if (declaration !is KtNamedFunction && (declaration as? KtNamedDeclaration)?.name != baseName) return false
        return declaration in mainDeclarations.getOrPut(file) {
            FileOwnerFinder(file, baseName, file.declarations.associateWith { roleOf(it) }, useCases).find().main
        }
    }

    private fun roleOf(declaration: KtDeclaration): DeclarationRole = roles.getOrPut(declaration) { DeclarationRole.of(declaration) }

    /** Empty when the reference does not resolve. */
    private fun targetsOf(reference: KtSimpleNameExpression): List<PsiElement?> = analyzed(reference) {
        reference.references.filterIsInstance<KtReference>().flatMap { it.resolveToSymbols() }.map { it.psi }
    }

    /** Whether [target] is [declaration] or inside it, such as a constructor. An `expect` one and its `actual` ones are the same. */
    private fun isPartOf(target: PsiElement, declaration: KtDeclaration): Boolean {
        val owner = target.parentsWithSelf.filterIsInstance<KtNamedDeclaration>().lastOrNull() ?: return false
        return owner == declaration ||
            (owner.isMultiplatform() && declaration.isMultiplatform() && owner.fqName == (declaration as KtNamedDeclaration).fqName)
    }

    private fun KtDeclaration.isMultiplatform(): Boolean =
        hasModifier(KtTokens.EXPECT_KEYWORD) || hasModifier(KtTokens.ACTUAL_KEYWORD)

    /** A place in [user], a declaration of a file, with the name of [used]. */
    private class Mention(
        val used: KtDeclaration,
        val user: KtDeclaration,
        val reference: KtSimpleNameExpression,
    )

    private class Use(
        val user: KtDeclaration,
        /** Else only the name is the same. */
        val isResolved: Boolean,
    )

    companion object {
        /** An operator can have users without its name, so nobody can tell. */
        fun canHelp(declaration: KtDeclaration): Boolean = declaration is KtNamedDeclaration &&
            (declaration.hasModifier(KtTokens.PRIVATE_KEYWORD) || declaration.isInternal()) &&
            !declaration.hasModifier(KtTokens.OPERATOR_KEYWORD)
    }
}

internal fun KtDeclaration.isInternal(): Boolean = hasModifier(KtTokens.INTERNAL_KEYWORD)

/** The name without `.kt` and without a platform suffix such as `.ios`. */
internal val KtFile.baseName: String get() = name.substringBefore('.')

private fun FqName.isEqualOrBelow(parent: FqName): Boolean = this == parent || asString().startsWith("$parent.")
