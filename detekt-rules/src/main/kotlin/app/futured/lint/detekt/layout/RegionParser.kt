package app.futured.lint.detekt.layout

import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiComment
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiWhiteSpace
import org.jetbrains.kotlin.kdoc.psi.api.KDoc
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtImportList
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.psiUtil.siblings
import org.jetbrains.kotlin.psi.psiUtil.startOffset
import org.jetbrains.kotlin.psi.psiUtil.startOffsetSkippingComments

/**
 * The declarations between [start] and [end] in one scope.
 * [name] is empty when the marker has none, which is a [RegionProblem], but the group is still known.
 */
internal class Region(
    val name: String,
    val start: PsiComment,
    val end: PsiComment,
    val nested: List<Region>,
) {
    operator fun contains(declaration: KtDeclaration): Boolean =
        declaration.startOffsetSkippingComments in start.startOffset..end.startOffset

    /**
     * Whether [declaration] stands in this region on the wrong side of one of the [functions] that the region counts for.
     * A region relaxes the place of private helpers and of nothing else, so a type or a preview between its functions
     * is as much out of place as without the region. [belongsBelow] is whether its section comes after that of the region.
     */
    fun misplaces(declaration: KtDeclaration, functions: List<KtNamedFunction>, belongsBelow: Boolean): Boolean {
        val offset = declaration.startOffsetSkippingComments
        return declaration in this &&
            functions.any { if (belongsBelow) offset < it.startOffsetSkippingComments else offset > it.startOffsetSkippingComments }
    }
}

/** The regions of one scope: its outermost regions in source order, and its malformed markers. */
internal class Regions(
    val roots: List<Region>,
    val problems: List<RegionProblem>,
    private val unknownExtents: List<TextRange>,
    private val isNoSeparator: (KtDeclaration) -> Boolean = { false },
    /** Regions that do not count as such any more, see [without]. Nothing is adjacent across their border. */
    private val dissolved: Set<Region> = emptySet(),
) {
    /** The regions around [declaration], from the outermost to the innermost one. Empty outside every region. */
    fun pathTo(declaration: KtDeclaration): List<Region> =
        generateSequence(roots.find { declaration in it }) { region -> region.nested.find { declaration in it } }.toList()

    /**
     * The regions that hold nothing but [declarations], so that moving those leaves them empty.
     * [target] is a declaration they move next to: a region around it does not get empty. The [moving] region goes with them.
     */
    fun emptiedBy(declarations: Collection<KtDeclaration>, target: KtDeclaration? = null, moving: Region? = null): List<Region> {
        val scope = declarations.firstOrNull()?.parent?.children.orEmpty().filterIsInstance<KtDeclaration>()
        fun isEmptied(region: Region): Boolean {
            val inside = scope.filter { it in region }
            return inside.isNotEmpty() && declarations.containsAll(inside) && (target == null || target !in region)
        }

        fun emptied(regions: List<Region>): List<Region> =
            regions.filter { it != moving }.flatMap { region -> listOf(region).filter { isEmptied(it) } + emptied(region.nested) }
        return emptied(roots)
    }

    /** The same without some outermost regions, whose declarations then count as standing outside. */
    fun without(regions: Set<Region>): Regions = Regions(roots - regions, problems, unknownExtents, isNoSeparator, dissolved + regions)

    /**
     * Whether [other] is the next declaration after [declaration], with no region between them, not even an empty one.
     * The [ignored] ones, and those that [isNoSeparator] holds for, do not count.
     */
    fun areAdjacent(declaration: KtDeclaration, other: KtDeclaration, ignored: Set<KtDeclaration> = emptySet()): Boolean =
        declaration.siblings(forward = true, withItself = false)
            .firstOrNull { it is KtDeclaration && it !in ignored && !isNoSeparator(it) } == other &&
            dissolved.none { (declaration in it) != (other in it) } &&
            roots.none { it.start.startOffset in declaration.startOffsetSkippingComments..other.startOffsetSkippingComments }

    /** Whether another region has the same name as [region], so that the name alone does not tell them apart. */
    fun hasTwin(region: Region): Boolean = twinsOf(region).isNotEmpty()

    /**
     * How a message calls [region], so that the words fit no other region of the scope: "the outer region `Work`", for example.
     * [start] is the shown name of the declaration it starts with. Regions that stand side by side differ in that one,
     * but a region inside another one of its name can start with the same declaration.
     */
    fun shown(region: Region, start: String?): String {
        val level = levelOf(region)
        val isClear = twinsOf(region).none { level.isEmpty() || levelOf(it) == level }
        return "the ${level}region ${if (region.name.isEmpty()) "without a name" else "`${region.name}`"}" +
            if (isClear || start == null) "" else " that starts with $start"
    }

    /** Whether a marker is missing in a way that a region might also hold [declaration]. */
    fun isExtentUnknownAt(declaration: KtDeclaration): Boolean =
        unknownExtents.any { it.contains(declaration.startOffsetSkippingComments) }

    private fun twinsOf(region: Region): List<Region> =
        generateSequence(roots) { level -> level.flatMap { it.nested }.ifEmpty { null } }.flatten()
            .filter { it != region && it.name == region.name }.toList()

    /** Where [region] stands among those of its name around it and inside it. Empty when there are none. */
    private fun levelOf(region: Region): String {
        val twins = twinsOf(region)
        val around = twins.count { region.start.startOffset in it.start.startOffset..it.end.startOffset }
        val hasInner = twins.any { it.start.startOffset in region.start.startOffset..region.end.startOffset }
        return when {
            around == 0 -> if (hasInner) "outer " else ""
            !hasInner -> "inner "
            around == 1 -> "2nd outermost "
            around == 2 -> "3rd outermost "
            else -> "${around + 1}th outermost "
        }
    }
}

private class RegionParser(
    private val scope: PsiElement,
    private val isNoSeparator: (KtDeclaration) -> Boolean,
) {
    private val fileText: String by lazy(LazyThreadSafetyMode.NONE) { scope.containingFile.text }
    private val declarations = scope.children.filterIsInstance<KtDeclaration>()
    private val open = ArrayDeque<OpenRegion>()
    private val roots = mutableListOf<Region>()
    private val problems = mutableListOf<RegionProblem>()
    private val unknownExtents = mutableListOf<TextRange>()

    fun parse(): Regions {
        scope.firstChild?.siblings()?.forEach { read(it) }
        while (open.isNotEmpty()) dropUnclosed(scope.textRange.endOffset)
        return Regions(roots, problems.sortedBy { it.marker.startOffset }, unknownExtents, isNoSeparator)
    }

    private fun read(element: PsiElement) {
        when (element) {
            is PsiWhiteSpace -> Unit

            is PsiComment -> readComment(element)

            is KtImportList -> element.firstChild?.siblings()?.forEach { read(it) }

            // The parser of Kotlin puts the comments around a declaration inside it.
            is KtElement -> if (element.textLength > 0) {
                element.edgeComments(PsiElement::getFirstChild, forward = true).forEach { readComment(it) }
                open.lastOrNull()?.hasContent = true
                element.edgeComments(PsiElement::getLastChild, forward = false).asReversed().forEach { readComment(it) }
            }
        }
    }

    private fun readComment(comment: PsiComment) {
        if (comment.tokenType != KtTokens.EOL_COMMENT) return
        val (keyword, name) = MARKER.matchEntire(comment.text)?.destructured ?: return
        if (!comment.isAloneOnItsLine()) return
        if (keyword == "region") {
            open.addLast(OpenRegion(comment, name.trim()))
        } else {
            close(comment, name.trim())
        }
    }

    private fun PsiComment.isAloneOnItsLine(): Boolean =
        fileText.substring(fileText.lastIndexOf('\n', startOffset - 1) + 1, startOffset).isBlank()

    private fun close(marker: PsiComment, closingName: String) {
        if (closingName.isNotEmpty() && open.any { it.name == closingName }) {
            while (open.last().name != closingName) dropUnclosed(marker.startOffset)
        }
        val region = open.removeLastOrNull()
        if (region == null) {
            val start = roots.lastOrNull()?.end ?: scope
            unknownExtents += TextRange(start.startOffset, marker.startOffset)
            addProblem(RegionProblem.Kind.ORPHANED, marker, regionName = "")
            return
        }

        when {
            region.name.isEmpty() -> addProblem(RegionProblem.Kind.UNNAMED, region.marker, region.name)
            closingName !in setOf("", region.name) -> addProblem(RegionProblem.Kind.MISMATCHED, marker, region.name, closingName)
            !region.hasContent && region.nested.isEmpty() -> addProblem(RegionProblem.Kind.EMPTY, region.marker, region.name)
        }
        siblingsOfNext() += Region(region.name, region.marker, marker, region.nested)
        open.lastOrNull()?.hasContent = true
    }

    /** Drops the innermost open region. The complete regions in it move to the region around it. */
    private fun dropUnclosed(endOffset: Int) {
        val region = open.removeLast()
        unknownExtents += TextRange(region.marker.startOffset, endOffset)
        addProblem(RegionProblem.Kind.UNCLOSED, region.marker, region.name)
        siblingsOfNext() += region.nested
        open.lastOrNull()?.hasContent = true
    }

    private fun siblingsOfNext(): MutableList<Region> = open.lastOrNull()?.nested ?: roots

    private fun addProblem(kind: RegionProblem.Kind, marker: PsiComment, regionName: String, closingName: String = "") {
        val neighbor = declarations.find { it.startOffsetSkippingComments > marker.startOffset } ?: declarations.lastOrNull()
        problems += RegionProblem(kind, marker, regionName, closingName, neighbor)
    }

    /** The comments before the first, or after the last, token of code in this declaration. */
    private fun PsiElement.edgeComments(edge: (PsiElement) -> PsiElement?, forward: Boolean): List<PsiComment> {
        val comments = mutableListOf<PsiComment>()
        var element = this
        while (true) {
            val code = edge(element)?.siblings(forward)?.firstOrNull { child ->
                if (child is PsiComment && child !is KDoc) comments += child
                child !is PsiWhiteSpace && child !is PsiComment && child.textLength > 0
            }
            element = code ?: return comments
        }
    }

    private class OpenRegion(
        val marker: PsiComment,
        val name: String,
    ) {
        val nested = mutableListOf<Region>()
        var hasContent = false
    }

    private companion object {
        val MARKER = Regex("""//\s*(region|endregion)(\s.*)?""")
    }
}

/**
 * Reads the regions of one [scope], a class body or a file.
 *
 * A marker is a line comment alone on its line: `// region Name` and `// endregion`, or `//region Name` and `//endregion`,
 * where the closing marker may repeat the name. The words are in lower case.
 * It counts only in the scope it stands in: the parser does not look into the declarations of [scope],
 * so markers in a function body or a nested class, and marker text in strings, KDoc and block comments, are no markers here.
 *
 * A marker inside a declaration, between an annotation and the keyword or between a property and its getter, is none either.
 * Its partner in the scope is then reported as unclosed or orphaned.
 *
 * Known gap: an ordinary comment that starts with the word "region" reads as a marker, as it does in the IDE.
 *
 * [isNoSeparator] tells which declarations keep the two functions around them adjacent, see [Regions.areAdjacent]. By default none.
 */
internal fun parseRegions(scope: PsiElement, isNoSeparator: (KtDeclaration) -> Boolean = { false }): Regions =
    RegionParser(scope, isNoSeparator).parse()
