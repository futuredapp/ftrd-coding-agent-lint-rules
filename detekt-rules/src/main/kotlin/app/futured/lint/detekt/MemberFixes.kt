package app.futured.lint.detekt

import app.futured.lint.detekt.layout.OverloadPlace
import app.futured.lint.detekt.layout.Region
import app.futured.lint.detekt.layout.RegionContentProblem
import app.futured.lint.detekt.layout.Regions
import app.futured.lint.detekt.layout.SeparatedOverload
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
        val raising = if (plan.raised.isRaising(
                member,
            )
        ) {
            raiseInitialization(checkNotNull(plan.raised.first), plan.raised.constructors)
        } else {
            null
        }
        val own = when {
            raising == null && move.isInRegion -> moveInRegion(move)

            overload != null -> joinOverloads(member.functions, overload)

            plan.joiningOf(member) != null -> joinOverloads(checkNotNull(plan.joiningOf(member)))

            else -> plan.placeOf(member)?.let { place ->
                val moving = if (member.region == null) member.declarations else member.functions
                "move ${movedPart(member)} ${places.shown(place)}${places.makeRoom(place, member)}" +
                    deletion(moving + place.leaving, place.anchor.target as? KtDeclaration, member.region) + hintFor(member, place)
            }
        }
        return listOfNotNull(raising, own?.let { if (raising == null) it else it.removePrefix("move ") }).joinToString(", and ")
    }

    /** What to add to the fix of [move]: a sentence about the overrides it passes, and another way when that is smaller. */
    fun hintAfter(move: Move): String {
        val place = if (move.isInRegion) null else plan.placeOf(move.member)
        val (from, to) = if (place?.anchor?.isUpFrom(move.member) == true) "below" to "above" else "above" to "below"
        val overrides = if (place?.passesOverrides == true) {
            " The interface overrides $from it belong $to it, in the regions of their interfaces."
        } else {
            ""
        }
        val isOther = move.isSplitting && !plan.raised.isRaising(move.member) &&
            initialization.below(move.member).size < arrangement.splitInitialization.size && plan.raised.isSolvedByRaising(move.member)
        return overrides + if (isOther) " Or ${raiseInitialization(move.member)}." else ""
    }

    /** Moves a function out of a region of another section. The nested types at the end of the region it goes to make room. */
    fun leaveRegion(function: KtNamedFunction, region: Region, isOnlyWay: Boolean = false): String {
        val place = checkNotNull(plan.placeOf(function))
        val hint = if (place.leaving.isEmpty() && !isOnlyWay) ", or into a region of its own" else ""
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
        val state = arrangement.members.filter { it.section <= Section.CONSTRUCTORS && it.first !in plan.raised.all() }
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
        // The overload can go below a property in its region itself.
        val along = moves.all.find { it.isInRegion && !plan.raised.isNeeded && place.overload in it.functionsAbove }
            ?.takeIf { plan.goingAbove(checkNotNull(it.member.region)).isEmpty() && innerRegionOf(place.overload, it) == null }
        val next = if (along == null) {
            "directly ${if (place.goesBelow) "below" else "above"} $target"
        } else {
            val before = along.functionsAbove.filter { it !in plan.helpers }.let { it.take(it.indexOf(place.overload) + 1) }
            "directly below ${targetIn(along)}, after ${names.shown(before)}, which also ${places.goOr(before.size)} there"
        }
        return "move ${names.shown(moving - place.leaving.toSet())} $next" +
            leaving.joinToString("") { (function, to) ->
                ", and ${names.shown(function)} ${places.shown(to)}${places.makeRoom(to, function)}"
            } +
            deletion(moving + leaving.flatMap { (_, to) -> to.leaving }, place.overload)
    }

    /**
     * The other way to join the initialization: move up the properties and `init` blocks below [member].
     * That is safe as long as they move together, because they pass functions and nested types only.
     * The constructors below them come along, because they belong above [member] too.
     */
    private fun raiseInitialization(member: Member, alsoRaised: List<Member> = emptyList()): String {
        val late = initialization.below(member).map { it.first }
        val early = arrangement.inPlace.lastOrNull { it.section <= Section.INITIALIZATION && it.isBefore(member) }?.first
        val first = names.shown(late.first())
        val what = if (late.size == 1) first else "the ${late.size} properties and `init` blocks from $first on, in their order,"
        val target = when (early) {
            null -> "to the top of the class"
            is KtEnumEntry -> "up, directly below ${names.shown(early)}"
            else -> "up to the other properties"
        }
        val order = if (initialization.isIn(late)) ", which keeps the order of the initialization" else ""
        val constructors = (alsoRaised + arrangement.inPlace.filter { it.section == Section.CONSTRUCTORS && member.isBefore(it) })
            .map { it.first }
        val along = if (constructors.isEmpty()) {
            ""
        } else {
            ", and ${names.shown(constructors)} directly below ${names.shown(late.last(), isLast = true)}"
        }
        return "move $what $target$order$along${deletion(late + constructors, early)}"
    }

    /**
     * Moves the functions of a region below the last property, which is in the region too.
     * A smaller region above the property moves with its functions, because its name can say whose functions it holds.
     * When something else has to go between the properties and the functions, the properties leave the region instead.
     */
    private fun moveInRegion(move: Move): String {
        val anchor = move.anchor.first
        val region = checkNotNull(move.member.region)
        val state = arrangement.members.filter { it.section <= Section.INITIALIZATION }.map { it.first }
        val between = plan.goingAbove(region)
        if (between.isNotEmpty()) {
            val inside = state.filter { it in region }
            return "move ${names.shown(inside)} out of ${names.shown(region)}, directly above ${names.shown(region)}, " +
                "before ${names.listed(
                    between.map {
                        places.shownEdge(it, isFirst = true)
                    },
                )}, which also ${places.goOr(between.size)} there" +
                deletion(inside)
        }
        // In source order, so that a helper stays below its operation.
        val (leaving, inside) = move.functionsAbove.partition { plan.isOutsider(it) || plan.separationOf(it) != null }
        val (leading, others) = inside.partition { it in plan.helpers }
        val helpersOf = leading.groupBy { plan.helpers.getValue(it) }
        // A helper that goes into the smaller region of its operation needs a step of its own.
        val along = helpersOf.filterKeys { it in others }.mapValues { (operation, helpers) ->
            helpers.filter {
                innerRegionOf(it, move) ==
                    innerRegionOf(operation, move)
            }
        }
        val alone = helpersOf.mapValues { (operation, helpers) ->
            helpers - along[operation].orEmpty().toSet()
        }.filterValues { it.isNotEmpty() }
        val moving = others.flatMap { listOf(it) + along[it].orEmpty() + joiningTo(it, move) }
        val shown = moving.map { function ->
            val inner = innerRegionOf(function, move).takeIf { function in inside }
            inner?.let { names.shown(it) + names.without(state.filter { property -> property in it }) } ?: names.shown(function)
        }
        val first = plan.goingBelow(moves.regionsToPass(move).single() ?: anchor, move.member.section)
        val target = if (first.isEmpty()) {
            "below ${targetIn(move)}"
        } else {
            "directly below ${targetIn(move)}, after ${names.listed(first.map { places.shownEdge(it, isFirst = false) })}, " +
                "which also ${places.goOr(first.size)} there"
        }
        val steps = listOf(shown.distinct()).filter { it.isNotEmpty() }.map { "${names.listed(it)} $target" } +
            alone.map { (operation, helpers) -> "${names.shown(helpers)} below ${names.shown(operation)}" } +
            leaving.map { function ->
                val separation = plan.separationOf(function)
                (separation?.let { joinOverloads(it) } ?: leaveRegion(function, region, isOnlyWay = true)).removePrefix("move ")
            }.distinct()
        val entering = others.flatMap { joiningTo(it, move) } + alone.values.flatten()
        return "move ${steps.joinToString(", and ")}${deletion(entering, anchor)}"
    }

    /** The smaller region that moves with [function], when [move] takes it below the last property of its region. */
    private fun innerRegionOf(function: KtNamedFunction, move: Move): Region? = regions.pathTo(function).find { move.anchor.first !in it }

    /** The overloads that [move] has to name. In a smaller region they come along with it. */
    private fun joiningTo(function: KtNamedFunction, move: Move): List<KtNamedFunction> =
        if (innerRegionOf(function, move) == null) plan.joiningTo(function) else emptyList()

    private fun targetIn(move: Move): String =
        moves.regionsToPass(move).single()?.let { names.shown(it) } ?: names.shown(move.anchor.first, isLast = true)

    private fun shown(regions: List<Region>) = names.listed(regions.map { names.shown(it) })

    /** A region moves without its other members, because each of them has a place of its own. */
    private fun movedPart(member: Member): String {
        val region = member.region ?: return names.shown(member.declarations)
        val inside = arrangement.members.filter { it != member && it.first in region }
        val ignored = plan.stayingBehind.filter { it in region }
        // The properties that move up to one in this region stay with it.
        val late = if (plan.raised.isNeeded && inside.any { it.section <= Section.INITIALIZATION }) {
            plan.raised.all().filter { it !in region }
        } else {
            emptyList()
        }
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

    /** A region allows a helper next to its operation, but not above a property. */
    private fun hintFor(member: Member, place: MemberPlace): String {
        val isHelper = member.section == Section.PRIVATE && member.region == null && member !in arrangement.splitInitialization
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
