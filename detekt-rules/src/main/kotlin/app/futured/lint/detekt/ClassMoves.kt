package app.futured.lint.detekt

import app.futured.lint.detekt.layout.FunctionBlock
import app.futured.lint.detekt.layout.FunctionOrder
import app.futured.lint.detekt.layout.OverloadPlace
import app.futured.lint.detekt.layout.Region
import app.futured.lint.detekt.layout.Regions

/** Which members of one class move, and past which other one. [MemberPlan] finds the exact places. */
internal class ClassMoves(
    val arrangement: Arrangement,
    private val regions: Regions,
    private val order: FunctionOrder,
) {
    val all: List<Move> = arrangement.outOfPlace.map { moveOf(it) }

    /**
     * The blocks in the order that the moves lead to. So overloads that a region separates are reported together with its position.
     * A function that goes to its overloads is not among them.
     */
    val blocksAfter: List<FunctionBlock>

    init {
        val members = arrangement.inPlace.toMutableList()
        val (staying, moving) = all.partition { it.isInRegion || needsInitialization(it) }
        members += staying.map { it.member }
        members.sortBy { it.offset }
        val (down, up) = moving.filter { overloadPlaceOf(it.member) == null }.partition { it.isDown }
        up.forEach { members.add(members.indexOf(it.anchor).coerceAtLeast(0), it.member) }
        down.asReversed().forEach { move ->
            val region = regions.pathTo(move.anchor.first).firstOrNull { move.member.first !in it }
            members.add(members.indexOfLast { it == move.anchor || region?.contains(it.first) == true } + 1, move.member)
        }
        blocksAfter = members.mapNotNull { it.block }
    }

    /** The place of a [member] next to its overloads that are in their place. */
    fun overloadPlaceOf(member: Member): OverloadPlace? =
        member.block?.let { order.placeIn(arrangement.inPlace.mapNotNull { other -> other.block }, it) }

    /**
     * Whether a function can't go below the last property, so that the property has to move up instead.
     * That is so when the property stands in a region whose functions belong below this one.
     */
    fun needsInitialization(move: Move): Boolean {
        if (move.isInRegion) return !canMoveInRegion(move)
        val region = move.anchor.region ?: regions.pathTo(move.anchor.first).firstOrNull { move.member.first !in it }
        return move.isSplitting && region != null && overloadPlaceOf(move.member) == null &&
            sectionOf(region, move.anchor) > move.member.section
    }

    /** The smaller regions around the last property that the functions above it stand outside of. Null stands for none. */
    fun regionsToPass(move: Move): List<Region?> =
        move.functionsAbove.map { function -> regions.pathTo(move.anchor.first).find { function !in it } }.distinct()

    /** The section that decides on which side of [region] something else belongs. */
    fun sectionOf(region: Region, anchor: Member): Section =
        arrangement.members.filter { member -> member.stayingFunctions.any { it in region } }.maxOfOrNull { it.section } ?: anchor.section

    /**
     * The last property is in the region too, maybe in a smaller region there. A function from outside that one goes below it.
     * When the functions would go to two places, or below a region that holds more than properties, their order can change.
     */
    private fun canMoveInRegion(move: Move): Boolean {
        val inner = regionsToPass(move)
        val holdsMore = inner.first()?.let { region ->
            arrangement.members.any {
                it.section != Section.INITIALIZATION &&
                    (it.declarations + it.first).any { member -> member in region }
            }
        }
        return inner.size == 1 && holdsMore != true
    }

    private fun moveOf(member: Member): Move {
        val around = arrangement.betweenFunctions[member]
        val candidates = (arrangement.inPlace + listOfNotNull(around)).distinct().sortedBy { it.offset }
        val above = candidates.lastOrNull { it.section < member.section && (member.isBefore(it) || it == around) }
        return Move(
            member,
            anchor = above ?: candidates.first { it.section > member.section },
            isDown = above != null,
            around,
            isSplitting = member in arrangement.splitInitialization,
        )
    }
}
