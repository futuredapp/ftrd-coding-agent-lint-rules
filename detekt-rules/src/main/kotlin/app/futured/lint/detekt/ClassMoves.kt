package app.futured.lint.detekt

import app.futured.lint.detekt.layout.FunctionBlock
import app.futured.lint.detekt.layout.OverloadPlace
import app.futured.lint.detekt.layout.Region
import app.futured.lint.detekt.layout.Regions

/** Which members of one class move, and past which other one. [MemberPlan] finds the exact places. */
internal class ClassMoves(
    val arrangement: Arrangement,
    private val regions: Regions,
    private val overloads: Overloads,
) {
    val all: List<Move> = arrangement.outOfPlace.map { moveOf(it) }

    /**
     * The blocks in the order that the moves lead to. So overloads that a region separates are reported together with its position.
     * A function that goes to its overloads is not among them.
     */
    val blocksAfter: List<FunctionBlock>

    init {
        val members = arrangement.inPlace.toMutableList()
        val (down, up) = all.filter { overloadPlaceOf(it.member) == null }.partition { it.isDown }
        up.forEach { members.add(members.indexOf(it.anchor).coerceAtLeast(0), it.member) }
        down.asReversed().forEach { move ->
            val region = regions.pathTo(move.anchor.first).firstOrNull { move.member.first !in it }
            members.add(members.indexOfLast { it == move.anchor || region?.contains(it.first) == true } + 1, move.member)
        }
        blocksAfter = members.mapNotNull { it.block }
    }

    /** The place of a [member] next to its overloads that are in their place. */
    fun overloadPlaceOf(member: Member): OverloadPlace? =
        member.block?.let { overloads.placeIn(arrangement.inPlace.mapNotNull { other -> other.block }, it) }

    /** The section that decides on which side of [region] something else belongs. */
    fun sectionOf(region: Region, anchor: Member): Section =
        arrangement.members.filter { member -> member.stayingFunctions.any { it in region } }.maxOfOrNull { it.section } ?: anchor.section

    private fun moveOf(member: Member): Move {
        val around = arrangement.betweenFunctions[member]
        val candidates = (arrangement.inPlace - arrangement.late.toSet() + listOfNotNull(around)).distinct().sortedBy { it.offset }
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
