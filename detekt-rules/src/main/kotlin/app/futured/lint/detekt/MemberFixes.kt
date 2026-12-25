package app.futured.lint.detekt

import app.futured.lint.detekt.layout.OverloadPlace
import app.futured.lint.detekt.layout.Region
import app.futured.lint.detekt.layout.RegionContentProblem
import app.futured.lint.detekt.layout.Regions
import app.futured.lint.detekt.layout.SeparatedOverload
import org.jetbrains.kotlin.psi.KtClassInitializer
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtEnumEntry
import org.jetbrains.kotlin.psi.KtNamedFunction

/** Writes the parts of a [MemberPlan] as fixes: what has to move, where it goes, and which regions that empties. */
internal class MemberFixes(
    private val names: MemberNames,
    private val regions: Regions,
    private val moves: ClassMoves,
    private val plan: MemberPlan,
) {
    private val arrangement = moves.arrangement
    private val initialization = Initialization(arrangement)
    private val places = PlaceTexts(names)

    fun fixOf(move: Move): String {
        val member = move.member
        val overload = plan.joinedPlaceOf(member)
        return when {
            overload != null -> joinOverloads(member.functions, overload)

            plan.joiningOf(member) != null -> joinOverloads(checkNotNull(plan.joiningOf(member)))

            else -> checkNotNull(plan.placeOf(member)).let { place ->
                val moving = if (member.region == null) member.declarations else member.functions
                "move ${movedPart(member)} ${places.shown(place)}${places.makeRoom(place, member)}" +
                    deletion(moving + place.leaving, place.anchor.target as? KtDeclaration, member.region) + hintFor(member, place)
            }
        }
    }

    /**
     * Moves [late] up to the properties above the functions, together with the late ones above it.
     * So it never passes one of them, whether somebody applies this fix alone or with the others of the report.
     */
    fun raise(late: Member): String =
        raise(arrangement.late.filter { !late.isBefore(it) }, arrangement.early.lastOrNull())

    /** What to add to the fix of [move]: a sentence about the overrides it passes, and another way when that is smaller. */
    fun hintAfter(move: Move): String {
        val place = plan.placeOf(move.member)
        val (from, to) = if (place?.anchor?.isUpFrom(move.member) == true) "below" to "above" else "above" to "below"
        val overrides = if (place?.passesOverrides == true) {
            " The interface overrides $from it belong $to it, in the regions of their interfaces."
        } else {
            ""
        }
        val (above, below) = arrangement.early.partition { it.isBefore(move.member) }
        val isOther = move.isSplitting && below.size < arrangement.splitInitialization.size && arrangement.isSolvedByRaising(move.member)
        return overrides + if (isOther) " Or ${raise(below, above.lastOrNull())}." else ""
    }

    /** Moves a function out of a region of another section. The nested types at the end of the region it goes to make room. */
    fun leaveRegion(function: KtNamedFunction, region: Region): String {
        val place = checkNotNull(plan.placeOf(function))
        val hint = if (place.leaving.isEmpty()) ", or into a region of its own" else ""
        return "move ${names.shown(
            function,
        )} out of ${names.shown(region)}, ${places.shown(place)}${places.makeRoom(place, function)}$hint" +
            deletion(listOf(function) + place.leaving)
    }

    fun startWithOperation(problem: RegionContentProblem): String {
        val anchor = plan.operationIn(problem)
        return "move ${names.shown(problem.functions)} below ${names.shown(anchor)}${deletion(problem.functions, anchor)}"
    }

    /**
     * Above the whole region around the [first] function, unless [function] is in it too.
     * When a property or a constructor stands below that, the two change places.
     * Then the place next to what stays is right before that and after it.
     */
    fun moveToTop(function: KtNamedFunction, first: KtNamedFunction): String {
        val place = checkNotNull(plan.placeOf(function))
        val state = arrangement.members.filter { it.section <= Section.CONSTRUCTORS && it !in arrangement.late }
        val region = regions.pathTo(first).find { function !in it }
        if (state.any { it.offset > (region?.start ?: first).textOffset }) {
            return "move ${names.shown(function)} ${places.shown(place)}${places.makeRoom(place, function)}" +
                deletion(listOf(function) + place.leaving, place.anchor.target as? KtDeclaration)
        }
        val top = region?.let { names.shown(it) } ?: names.shown(first)
        // The first function can go down itself. Then the one that stays marks the place too.
        val staying = place.anchor.takeIf { it.isAbove && it.target != null }?.let { places.shownTarget(it) }
        val direct = if (place.isDirect) "directly " else ""
        return "move ${names.shown(
            function,
        )} ${direct}above ${names.listed(listOfNotNull(top, staying).distinct())}${places.between(place)}" +
            deletion(listOf(function), first)
    }

    fun joinOverloads(problem: SeparatedOverload): String {
        if (!plan.isTravelling(problem.moving)) return joinOverloads(plan.withHelpers(problem.moving), problem.place)
        val place = checkNotNull(plan.placeOf(problem.moving.first()))
        return "move ${names.shown(problem.moving)} ${places.shown(place)}${places.makeRoom(place, problem.moving.last())}" +
            deletion(problem.moving + place.leaving)
    }

    private fun joinOverloads(moving: List<KtNamedFunction>, place: OverloadPlace): String {
        val target = place.region?.let { names.shown(it) } ?: names.shown(place.overload)
        val leaving = place.leaving.map { it to checkNotNull(plan.placeOf(it)) }
        val next = "directly ${if (place.goesBelow) "below" else "above"} $target"
        return "move ${names.shown(moving - place.leaving.toSet())} $next" +
            leaving.joinToString("") { (function, to) ->
                ", and ${names.shown(function)} ${places.shown(to)}${places.makeRoom(to, function)}"
            } +
            deletion(moving + leaving.flatMap { (_, to) -> to.leaving }, place.overload)
    }

    /** Moves the [late] properties and `init` blocks below [early], or to the top. That is safe, because they keep their order. */
    private fun raise(late: List<Member>, early: Member?): String {
        val declarations = late.map { it.first }
        val last = names.shown(declarations.last(), isLast = declarations.size == 1 && names.isFinalInitializer(declarations.last()))
        val what = if (declarations.size == 1) {
            last
        } else {
            val end = if (declarations.last() is KtClassInitializer) "this `init` block" else last
            "the ${declarations.size} properties and `init` blocks from ${names.shown(declarations.first())} to $end, in their order,"
        }
        val target = when (early?.first) {
            null -> "to the top of the class"
            is KtEnumEntry -> "up, directly below ${names.shown(early.first)}"
            else -> "up to the other properties"
        }
        val order = if (initialization.isIn(declarations)) ", which keeps the order of the initialization" else ""
        return "move $what $target$order${deletion(declarations, early?.first)}"
    }

    private fun shown(regions: List<Region>) = names.listed(regions.map { names.shown(it) })

    /** A region moves without its other members, because each of them has a place of its own. */
    private fun movedPart(member: Member): String {
        val region = member.region ?: return names.shown(member.declarations)
        val inside = arrangement.members.filter { it != member && it.first in region }
        val ignored = plan.stayingBehind.filter { it in region }
        // The properties that move up to one in this region stay with it.
        val late = if (inside.any { it in arrangement.early }) arrangement.late.map { it.first }.filter { it !in region } else emptyList()
        val left = (inside.map { it.main } + ignored).sortedBy { it.textOffset }
        val others = left.map { names.shown(it) } + late.map { names.shown(it, isLast = names.isFinalInitializer(it)) }
        return names.shown(region) + if (others.isEmpty()) "" else " without ${names.listed(others)}"
    }

    /**
     * What to do about the regions that a move of [declarations] next to [next] empties. The [keeping] region moves with them.
     * Others are only empty after more fixes of the report.
     */
    private fun deletion(declarations: List<KtDeclaration>, next: KtDeclaration? = null, keeping: Region? = null): String {
        val own = regions.emptiedBy(declarations, next, keeping)
        val together = plan.emptied.filter { region -> region !in own && declarations.any { it in region } }
        return (if (own.isEmpty()) "" else ", and delete ${shown(own)}, which ${if (own.size == 1) "is" else "are"} then empty") +
            if (together.isEmpty()) "" else ", and delete ${shown(together)} once ${if (together.size == 1) "it is" else "they are"} empty"
    }

    /** A region allows a helper next to its operation. */
    private fun hintFor(member: Member, place: MemberPlace): String {
        val isHelper = member.section == Section.PRIVATE && member.region == null
        val isBelowFunction = !place.anchor.isAbove && (place.anchor.target is Region || place.anchor.target is KtNamedFunction)
        return if (isHelper && isBelowFunction && place.leaving.isEmpty()) REGION_HINT else ""
    }

    private fun Anchor.isUpFrom(member: Member): Boolean = when (val target = target) {
        is Region -> target.start.textOffset < member.offset
        is KtDeclaration -> target.textRange.startOffset < member.offset
        else -> false
    }

    private companion object {
        const val REGION_HINT = ", or put it below the function it helps and wrap both in `// region <Name>` and `// endregion`"
    }
}
