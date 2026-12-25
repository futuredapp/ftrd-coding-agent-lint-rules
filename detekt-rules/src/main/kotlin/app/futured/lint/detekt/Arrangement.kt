package app.futured.lint.detekt

import app.futured.lint.detekt.layout.FunctionBlock
import app.futured.lint.detekt.layout.Region
import app.futured.lint.detekt.layout.inOrder
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.psiUtil.startOffsetSkippingComments

/**
 * The members of a class by whether they stay. The [late] properties and `init` blocks move up to the [early] ones, all in their order.
 * That never changes what the class does, because they pass functions, constructors and types only.
 * So for all other members they count as being at the top already, and nothing else moves because of them.
 */
internal class Arrangement(
    val members: List<Member>,
) {
    /** The properties and `init` blocks below a function or a secondary constructor that belongs below them. */
    val late: List<Member>

    /** The enum entries, properties and `init` blocks that stand above all of those. */
    val early: List<Member>

    /** The nested types above the last one of [early]. */
    val splitInitialization: List<Member>

    /** The members that a region [misplaces][Member.misplaces], each with that region. */
    val betweenFunctions: Map<Member, Member>

    /** What stays, in the order it has once the [late] ones have moved. */
    val inPlace: List<Member>

    /** Those of [inPlace] that stand at the start of a region with functions. The region is the one to go next to, not they. */
    val constructorsInRegions: List<Member>

    init {
        val firstFunction = members.find { it.section in Section.CONSTRUCTORS..Section.PRIVATE }
        val (state, others) = members.partition { it.section <= Section.INITIALIZATION }
        val (below, above) = state.partition {
            it.section == Section.INITIALIZATION && firstFunction != null && firstFunction.isBefore(it)
        }
        late = below
        early = above
        val lastInitialization = early.lastOrNull { it.section == Section.INITIALIZATION }
        // Properties and init blocks stay, so a type above the last one has to move.
        val (splitting, rest) = others.partition { lastInitialization != null && it.isBefore(lastInitialization) }
        splitInitialization = splitting
        betweenFunctions = rest.mapNotNull { member -> members.find { it.misplaces(member) }?.let { member to it } }.toMap()
        val free = rest - betweenFunctions.keys
        // A constructor at the start of a region moves alone, so nothing has to make room for it.
        val inRegions = free.filter {
            it.section == Section.CONSTRUCTORS &&
                members.any { other -> other.region?.contains(it.first) == true }
        }
        val ordered = inOrder(free - inRegions.toSet()) { it.section.ordinal }
        constructorsInRegions = inRegions.filter { constructor ->
            ordered.none { it.section > Section.CONSTRUCTORS && it.isBefore(constructor) }
        }
        inPlace = early + late + (ordered + constructorsInRegions).sortedBy { it.offset }
    }

    val outOfPlace: List<Member> get() = members - inPlace.toSet()

    /** Whether [type], one of [splitInitialization], has no finding any more once the properties below it have moved up instead. */
    fun isSolvedByRaising(type: Member): Boolean = members.none { it.section in Section.CONSTRUCTORS..Section.PRIVATE } &&
        type in inOrder(splitInitialization.filterNot { it.isBefore(type) }) { it.section.ordinal }
}

/**
 * One thing that has a place in the order: a property, a type and so on, or a [block] of functions, or the [region] of an interface.
 * [first] is its first declaration, [main] the one that stands for it.
 */
internal class Member(
    /** Where it belongs, see [LayoutChecks.placeOf]. */
    val section: Section,
    val first: KtDeclaration,
    val region: Region? = null,
    val functions: List<KtNamedFunction> = emptyList(),
    val block: FunctionBlock? = null,
    /** Helpers at the start of the [region]. They have to move, so nothing is out of place because of them. */
    private val leadingHelpers: Set<KtNamedFunction> = emptySet(),
    /** What it is, for the words of a message. */
    val kind: Section = section,
) {
    val main: KtDeclaration = block?.takeIf { region == null }?.main ?: first
    val declarations: List<KtDeclaration> = functions.ifEmpty { listOf(first) }

    /** The [functions] that decide where the region stands, and on which side of them another member of the region does. */
    val stayingFunctions = functions - leadingHelpers
    val offset = (stayingFunctions.firstOrNull() ?: first).startOffsetSkippingComments

    fun isBefore(other: Member) = offset < other.offset

    /** Whether this is a region, and [other] stands in it on the wrong side of a function. */
    fun misplaces(other: Member): Boolean =
        other.section != section && region?.misplaces(other.first, stayingFunctions, belongsBelow = other.section > section) == true
}

/** What [member] has to do to stand in its place: go below [anchor] when it [isDown], and else above it. */
internal data class Move(
    val member: Member,
    val anchor: Member,
    val isDown: Boolean,
    /** The region that has the member between its functions, see [Arrangement.betweenFunctions]. */
    val around: Member?,
    val isSplitting: Boolean,
)

internal enum class Section(
    val noun: String?,
    /** What a region in this section holds. */
    val functions: String = "public",
) {
    /** They have to come first, so they never move. */
    ENUM_ENTRIES(null),
    INITIALIZATION("a property"),
    CONSTRUCTORS(null),
    ENTRY_POINT("the entry point"),
    PUBLIC("a public function"),
    INTERFACES("the implementation of an interface"),
    INTERNAL_OR_PROTECTED("an internal or protected function", functions = "internal or protected"),
    PRIVATE("a private function", functions = "private"),
    NESTED_TYPES("a nested type"),
    COMPANION(null),
}
