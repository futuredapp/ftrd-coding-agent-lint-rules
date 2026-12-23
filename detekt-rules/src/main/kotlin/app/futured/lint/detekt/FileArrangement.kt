package app.futured.lint.detekt

import app.futured.lint.detekt.layout.FunctionBlock
import app.futured.lint.detekt.layout.Region
import app.futured.lint.detekt.layout.inOrder
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.psiUtil.startOffsetSkippingComments

/** The members of a file by whether they stay, and the direction in which each of the others has to move. */
internal class FileArrangement(
    private val members: List<FileMember>,
    /** What only previews use, in its ordinary section. It is right there and among the previews, and makes no other member wrong. */
    helpers: List<FileMember> = emptyList(),
) {
    /** The members that a region misplaces, each with that region. */
    private val betweenFunctions = members.mapNotNull { member -> members.find { it.misplaces(member) }?.let { member to it } }.toMap()

    private val ownInPlace: List<FileMember> = largestPartInOrder(members - betweenFunctions.keys)

    /** Each one in the section where it stands, or among the previews when it stands in neither place. */
    val helpers: List<FileMember> = helpers.map { helper ->
        if (isAmongPreviews(helper) || !isInSection(helper)) helper.asPreview() else helper
    }
    private val misplacedHelpers = this.helpers.filter { it.section == FileSection.PREVIEWS && !isAmongPreviews(it) }
    val inPlace: List<FileMember> = (ownInPlace + this.helpers - misplacedHelpers.toSet()).sortedBy { it.offset }
    val moves: List<FileMove> = (members - ownInPlace.toSet()).map { moveOf(it) } +
        misplacedHelpers.map { helper -> FileMove(helper, production.last { it.end > helper.offset }, isDown = true, isAround = false) }
    private val production: List<FileMember> get() = ownInPlace.filter { it.section != FileSection.PREVIEWS }

    private fun isAmongPreviews(helper: FileMember): Boolean = production.none { it.end > helper.offset }

    private fun isInSection(helper: FileMember): Boolean = ownInPlace.none {
        (it.precedes(helper) && it.end > helper.offset) || (helper.precedes(it) && it.offset < helper.offset)
    }

    /**
     * A type may stand on either side of a composable that is free, but not below a function that comes after the types.
     * That is no order of ranks. So this tries each place where the types can end, and there the ranks are enough.
     */
    private fun largestPartInOrder(candidates: List<FileMember>): List<FileMember> {
        if (candidates.none { it.isFree }) return inOrder(candidates) { it.section.ordinal }
        val ends = listOf(0) + candidates.indices.filter { candidates[it].isType }.map { it + 1 }
        val parts = ends.map { end ->
            val (types, others) = candidates.filterIndexed { index, member ->
                member.isFree || member.isType == index < end
            }.partition { it.isType }
            (types + inOrder(others) { it.section.ordinal }).sortedBy { it.offset }
        }
        return parts.minWith(compareBy({ -it.size }, { part -> part.sumOf { it.section.ordinal } }))
    }

    private fun moveOf(member: FileMember): FileMove {
        val around = betweenFunctions[member]
        val candidates = (ownInPlace + listOfNotNull(around)).distinct().sortedBy { it.offset }
        val above = candidates.lastOrNull { it.precedes(member) && (member.offset < it.offset || it == around) }
        val anchor = above ?: candidates.first { member.precedes(it) }
        return FileMove(member, anchor, isDown = above != null, isAround = anchor == around)
    }
}

internal enum class FileSection { MAIN, IMPLEMENTATION, RELATED_TYPES, ERROR_TEMPLATES, PUBLIC, INTERNAL, PRIVATE, PREVIEWS }

/** One thing that has a place in the order: one type or preview, a [block] of functions, or a [region] that holds one section only. */
internal class FileMember(
    val section: FileSection,
    val declarations: List<KtDeclaration>,
    val region: Region? = null,
    val block: FunctionBlock? = null,
    /** Functions that have to move inside the [region] or out of it, so nothing is out of place because of them. */
    displaced: Set<KtNamedFunction> = emptySet(),
    /** Whether the types may stand on either side of this block of composables. */
    val isFree: Boolean = false,
) {
    val first: KtDeclaration = declarations.first()

    /** Stands for the member in its identity, and in a message when there is no [region]. */
    val main: KtDeclaration = if (region == null) block?.main ?: first else block?.functions?.first { it !in displaced } ?: first

    /** The functions that decide on which side of the block another declaration of its region stands. */
    val functions: List<KtNamedFunction> = block?.functions.orEmpty() - displaced
    val offset = (functions.firstOrNull() ?: first).startOffsetSkippingComments
    val end = (functions.lastOrNull() ?: declarations.last()).startOffsetSkippingComments
    val isType = section == FileSection.RELATED_TYPES
    val isSingleTypeOrPreview = block == null && region == null

    fun asPreview() = FileMember(FileSection.PREVIEWS, declarations)

    /** Whether this has to stand above [other]. */
    fun precedes(other: FileMember): Boolean = section < other.section && !(isType && other.isFree)

    fun misplaces(other: FileMember): Boolean = block != null && (precedes(other) || other.precedes(this)) &&
        region?.misplaces(other.first, functions, belongsBelow = precedes(other)) == true
}

/** What [member] has to do to stand in its place: go below [anchor] when it [isDown], and else above it. */
internal class FileMove(
    val member: FileMember,
    val anchor: FileMember,
    val isDown: Boolean,
    /** Whether the anchor is the region around the member, which has it between its functions. */
    val isAround: Boolean,
)
