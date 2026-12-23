package app.futured.lint.detekt

import app.futured.lint.detekt.layout.inOrder
import org.jetbrains.kotlin.psi.KtDeclaration

/**
 * The properties and `init` blocks that move up to the others above them, as the way out for functions that have no place below them.
 * [isNeeded] is false in most classes: there the functions move below the properties.
 */
internal class RaisedInitialization(
    private val moves: ClassMoves,
) {
    private val arrangement = moves.arrangement

    /** Whether the late properties and `init` blocks move up, because one of the functions above them has no place below them. */
    val isNeeded: Boolean = moves.all.any { moves.needsInitialization(it) }

    /**
     * The members whose fix is to move those properties up. So do constructors, which belong next to them, and
     * a region that has the last property inside, because its functions can't go below a property that leaves it.
     */
    private val raising: Set<Member> = if (isNeeded) {
        moves.all.filter { it.isSplitting && (it.isInRegion || it.member.section == Section.CONSTRUCTORS || moves.needsInitialization(it)) }
            .map { it.member }.toSet()
    } else {
        emptySet()
    }

    /** The first one above the properties that move up. All these fixes move the same ones, so that they fit together. */
    val first: Member? = raising.minByOrNull { it.offset }

    /** The constructors above the last property and below a function that stays. They go up next to the properties. */
    val constructors: List<Member> = raising.filter { member ->
        member.section == Section.CONSTRUCTORS && raising.any { it.section > Section.CONSTRUCTORS && it.isBefore(member) }
    }

    /** The members in the order of the class that stay where they are, or get there with the others that move up. */
    fun inPlace(): List<Member> = if (isNeeded) inPlaceAfter(checkNotNull(first), raising) else inPlaceNow()

    /** The properties and constructors that move up. */
    fun all(): List<KtDeclaration> {
        if (!isNeeded) return emptyList()
        val top = checkNotNull(first)
        return (arrangement.inPlace.filter { it.section <= Section.CONSTRUCTORS && top.isBefore(it) } + constructors)
            .map { it.first }
    }

    /** Whether [member] has no finding any more once the properties below it have moved up, and nothing else has. */
    fun isSolvedByRaising(member: Member): Boolean = member in inPlaceAfter(member, arrangement.splitInitialization)

    fun isRaising(member: Member) = member in raising

    fun isRaising(first: KtDeclaration) = raising.any { it.first == first }

    private fun inPlaceNow(): List<Member> {
        // A region whose functions go below a property inside it stands where that property does.
        val inRegion = moves.all.filter { it.isInRegion }.associate { it.member to it.anchor }
        return (arrangement.inPlace + inRegion.keys)
            .sortedWith(compareBy({ (inRegion[it] ?: it).offset }, { it in inRegion }))
    }

    /** What stays, in its new order, once the properties and constructors below [member] have moved to the others above it. */
    private fun inPlaceAfter(member: Member, candidates: Collection<Member>): List<Member> {
        val (stable, rest) = arrangement.inPlace.partition { it.section <= Section.CONSTRUCTORS }
        val first = stable + candidates.filter { it.section == Section.CONSTRUCTORS && it in raising }
        val splitting = (candidates - first.toSet()).sortedBy { it.offset }
            .filter { candidate -> arrangement.members.none { it.misplaces(candidate) } && !candidate.isBefore(member) }
            .filter { candidate -> rest.none { it.section < candidate.section } }
        return first.sortedBy { it.section } + inOrder(splitting) { it.section.ordinal } + rest
    }
}
