package app.futured.lint.detekt

import app.futured.lint.detekt.layout.OverloadPlace
import app.futured.lint.detekt.layout.Region
import app.futured.lint.detekt.layout.Regions
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.psiUtil.startOffset
import org.jetbrains.kotlin.psi.psiUtil.startOffsetSkippingComments

/**
 * Finds what to name as the place of something that moves. That is a member or region that is still there after all fixes.
 *
 * @param staying what stays, in its final order
 * @param displaced what is in its place, but leaves it to join its overloads
 */
internal class Anchors(
    private val moves: ClassMoves,
    private val regions: Regions,
    private val raised: RaisedInitialization,
    private val staying: List<Member>,
    private val displaced: List<Member>,
    private val movingRegions: List<Region>,
    private val outsiders: List<KtNamedFunction>,
    private val unplaced: List<KtNamedFunction>,
    private val ignored: List<KtDeclaration>,
    private val overloads: Overloads,
) {
    private val arrangement = moves.arrangement

    fun anchorFor(traveller: Traveller): Anchor {
        val section = traveller.section
        belowRaised(traveller)?.let { return pastUnplaced(pastOverloads(it, traveller), traveller) }
        val steady = staying.filter { isSteady(it, traveller) }
        val above = steady.lastOrNull { it.section < section || (!traveller.isDown && it.section == section) }
        val below = steady.firstOrNull { it.section > section || (traveller.isDown && it.section == section) }
        val anchors = listOfNotNull(above, below).map { anchorNextTo(it, traveller) }
            .let { if (traveller.isDown || traveller.isLeaving) it else it.asReversed() }
        val anchor = anchors.find { beyondAnchor(it, traveller).isEmpty() } ?: anchors.firstOrNull()
        return pastUnplaced(anchor?.let { pastOverloads(it, traveller) } ?: Anchor(null, isAbove = false, staying.size), traveller)
    }

    fun anchorAt(target: Any, isAbove: Boolean, closeness: Int = 0): Anchor {
        val inside = staying.indices.filter { staying[it] == target || (target is Region && staying[it].first in target) }
            .let { all -> if (raised.isNeeded && target is Region) all.filter { staying[it].section > Section.CONSTRUCTORS } else all }
        val gap = if (isAbove) inside.minOrNull() else inside.maxOrNull()?.plus(1)
        val shown = if (target is Member) (if (isAbove) target.first else target.declarations.last()) else target
        return Anchor(shown, isAbove, gap ?: staying.size, closeness)
    }

    fun anchorAt(place: OverloadPlace): Anchor {
        val closeness = if (place.goesBelow) -1 else 1
        val target = place.region ?: regions.pathTo(place.overload).firstOrNull()
        val home = target ?: staying.find { place.overload in it.functions }
        val anchor = home?.let { anchorAt(it, !place.goesBelow, closeness) } ?: Anchor(place.overload, !place.goesBelow, -1, closeness)
        // Inside a region it is next to nothing else that moves.
        return if (place.region == null && target != null) anchor.copy(target = place.overload, gap = -1) else anchor
    }

    fun leavingFrom(region: Region, isAbove: Boolean, traveller: Traveller): List<Member> {
        val leaving = staying.filter { it.region == null && it.first in region && it.first != traveller.first }
            .filter { if (isAbove) it.section < traveller.section else it.section > traveller.section }
        // The late properties can be in the region by then, below the others.
        val late = if (raised.isNeeded && leaving.any { it.section <= Section.INITIALIZATION }) {
            staying.filter { it.section == Section.INITIALIZATION && it.first in raised.all() }
        } else {
            emptyList()
        }
        return (leaving + late).distinct()
    }

    /** What stands on the wrong side of [traveller] next to its anchor until another fix moves it, or the region around it. */
    fun beyondAnchor(anchor: Anchor, traveller: Traveller): List<Any> {
        val offset = anchor.target?.let { offsetOf(it) }
        if (offset == null || anchor.closeness != 0) return emptyList()
        // The properties that move up are part of the same fix, so they are not in the way.
        val unsteady = staying.filter { !isSteady(it, traveller) && (!raised.isNeeded || it.section > Section.CONSTRUCTORS) }
        return (displaced + unsteady).filter { traveller.first !in it.declarations }.filter { member ->
            if (anchor.isAbove) {
                member.section > traveller.section && member.offset < offset
            } else {
                member.section < traveller.section && member.offset > offset
            }
        }.flatMap { member ->
            val edge = if (anchor.isAbove) member.first else member.declarations.last()
            listOfNotNull(regions.pathTo(member.first).firstOrNull(), edge.takeIf { member.region == null })
        }.distinct()
    }

    fun offsetOf(target: Any): Int =
        if (target is Region) target.start.startOffset else (target as KtDeclaration).startOffsetSkippingComments

    /** Goes on below the next member of the section as long as the place would separate overloads that stand together now. */
    private fun pastOverloads(anchor: Anchor, traveller: Traveller): Anchor {
        if (anchor.isAbove) return anchor
        val previous = staying.getOrNull(anchor.gap - 1)?.takeIf { it.section == traveller.section }
        val next = staying.getOrNull(anchor.gap)?.takeIf { it.section == traveller.section && isSteady(it, traveller) }
        val above = overloads.keysOf(previous?.functions.orEmpty())
        return next?.takeIf { below -> below.functions.any { overloads.keyOf(it) in above } }
            ?.let { pastOverloads(anchorAt(it.region ?: it, isAbove = false), traveller) } ?: anchor
    }

    /**
     * The place below the last property, when another fix moves that one up. It has to be right before that and after it.
     * So it is next to the region of the property, or else next to something further below.
     */
    private fun belowRaised(traveller: Traveller): Anchor? {
        if (!raised.isNeeded || !traveller.isDown || raised.isRaising(traveller.first)) return null
        val (state, others) = staying.partition { it.section <= Section.CONSTRUCTORS }
        val last = state.filter { it.section < traveller.section }.maxByOrNull { it.offset } ?: return null
        if (others.any { it.section < traveller.section && it.offset > last.offset && isSteady(it, traveller) }) return null

        return stayingRegionOf(last, others, traveller)?.let { anchorAt(it, isAbove = false) } ?: nextAfter(last, others, traveller)
    }

    /** The region of [last], the last property, when there is more in it that stays. */
    private fun stayingRegionOf(last: Member, others: List<Member>, traveller: Traveller): Region? =
        regions.pathTo(last.first).firstOrNull()?.takeIf { region ->
            region !in movingRegions && others.any { it.first in region } && moves.sectionOf(region, last) <= traveller.section
        }

    private fun nextAfter(last: Member, others: List<Member>, traveller: Traveller): Anchor {
        val next = others.filter { it.offset > last.offset && it.section >= traveller.section }
            .find { !raised.isRaising(it) && isSteady(it, traveller) }
        return next?.let { anchorNextTo(it, traveller) }?.takeIf { it.isAbove }
            ?: unplaced.find { it.startOffsetSkippingComments > last.offset }?.takeIf { traveller.section < Section.INTERFACES }
                ?.let { Anchor(edgeOf(it), isAbove = true, staying.size) }
            ?: Anchor(null, isAbove = false, staying.size)
    }

    /** Whether [member] is still at its place after all fixes, and in the same region. */
    private fun isSteady(member: Member, traveller: Traveller): Boolean {
        val isRaised = raised.isNeeded && member.section <= Section.CONSTRUCTORS
        // A region stays although its properties move up, when there is more in it.
        val region = regions.pathTo(member.first).firstOrNull()?.takeIf { it.holdsNot(traveller) }
        val hasMore = region != null && moves.sectionOf(region, member) <= traveller.section &&
            staying.any { it.section > Section.CONSTRUCTORS && it.first in region }
        return movingRegions.none { member.first in it } && (!isRaised || hasMore)
    }

    private fun anchorNextTo(member: Member, traveller: Traveller): Anchor {
        val region = member.region ?: regions.pathTo(member.first).firstOrNull { it.holdsNot(traveller) }
        val isAbove = (region?.let { moves.sectionOf(it, member) } ?: member.section).let { section ->
            section > traveller.section || (region == null && section == traveller.section && traveller.isDown)
        }
        // The properties of a region without functions stay in it, so everything else goes below that region.
        val isState = region != null && staying.any { it.section <= Section.INITIALIZATION && it.first in region } &&
            arrangement.members.none { other -> other.functions.any { it in region } }
        return anchorAt(region ?: member, isAbove && !(isState && traveller.section > Section.INITIALIZATION))
    }

    /** One that leaves its region has a place outside it. */
    private fun Region.holdsNot(traveller: Traveller) = traveller.first !in this || traveller.first in outsiders

    /**
     * The overrides without a region stand in the gap that [anchor] is at an edge of. What belongs below the interfaces goes to
     * the lower end of the gap, and what belongs above them to the upper one.
     */
    private fun pastUnplaced(anchor: Anchor, traveller: Traveller): Anchor {
        val previous = staying.getOrNull(anchor.gap - 1)
        val next = staying.getOrNull(anchor.gap)
        val hasLeavers = (anchor.target as? Region)?.let { leavingFrom(it, anchor.isAbove, traveller).isNotEmpty() } == true
        val between = unplacedBetween(previous, next)
        val isFirst = previous == null && between.isNotEmpty() && !hasIgnored(between.first(), isAbove = true)
        if (between.isEmpty() || hasLeavers) return anchor
        return when {
            traveller.section == Section.INTERFACES || (traveller.section > Section.INTERFACES) == anchor.isAbove ->
                anchor.copy(isLower = anchor.isAbove)

            traveller.section > Section.INTERFACES -> belowUnplaced(anchor, traveller, between.last())

            else -> previous?.let { steadyNextTo(it, traveller) }?.takeIf { !it.isAbove }
                ?: Anchor(edgeOf(between.first()), isAbove = true, anchor.gap, isAtEnd = isFirst)
        }
    }

    /** The place below [last], the last override in the gap of [anchor]. */
    private fun belowUnplaced(anchor: Anchor, traveller: Traveller, last: KtNamedFunction): Anchor {
        val previous = staying.getOrNull(anchor.gap - 1)
        val next = staying.getOrNull(anchor.gap)
        // The regions that these overrides get go above an internal function that stays, so they are not in the way of the private ones.
        val isFarBelow = traveller.section <= Section.PRIVATE && previous != null && previous.section > Section.INTERFACES
        val isLast = next == null && !hasIgnored(last, isAbove = false)
        // A property that moves up can stand below these overrides. Then only the end of the class is right before that and after it.
        val isBeforeRaised = raised.isNeeded && staying.any { it.offset > last.startOffsetSkippingComments }
        return when {
            isFarBelow -> anchor

            next == null && isBeforeRaised -> Anchor(null, isAbove = false, anchor.gap, isLower = true)

            else -> next?.let { steadyNextTo(it, traveller) }?.takeIf { it.isAbove }?.copy(isLower = true)
                ?: Anchor(edgeOf(last), isAbove = false, anchor.gap, isLower = true, isAtEnd = isLast)
        }
    }

    /** Whether a member without a place stands beyond [function]. Then what goes next to the function need not go beyond that one too. */
    private fun hasIgnored(function: KtNamedFunction, isAbove: Boolean): Boolean =
        ignored.any { (it.startOffset < function.startOffset) == isAbove }

    private fun steadyNextTo(member: Member, traveller: Traveller): Anchor? =
        if (isSteady(member, traveller)) anchorNextTo(member, traveller) else null

    private fun unplacedBetween(previous: Member?, next: Member?): List<KtNamedFunction> {
        val from = previous?.declarations?.last()?.startOffsetSkippingComments ?: -1
        val to = next?.offset ?: Int.MAX_VALUE
        return unplaced.filter { function ->
            val region = regions.pathTo(function).firstOrNull()
            function.startOffsetSkippingComments in from..to && staying.none { region != null && it.first in region }
        }
    }

    private fun edgeOf(function: KtNamedFunction): Any = regions.pathTo(function).firstOrNull() ?: function
}

/** What something goes next to: a declaration, or a region as a whole. Null only when nothing in the class stays. */
internal data class Anchor(
    val target: Any?,
    val isAbove: Boolean,
    /** How many of the members that stay are above it. Negative inside a region, where nothing else goes. */
    val gap: Int,
    /** Negative directly below the overload it joins, positive directly above one, and 0 for everything else. */
    val closeness: Int = 0,
    /** Below the overrides without a region that stand in the gap. */
    val isLower: Boolean = false,
    /** Whether nothing else stands beyond the [target], which has no fixed place itself. */
    val isAtEnd: Boolean = false,
) {
    /** Whether both name the same place. Without a target that is the end of the class. */
    fun isNextTo(other: Anchor): Boolean = gap == other.gap && (isLower == other.isLower || (target == null && other.target == null))
}
