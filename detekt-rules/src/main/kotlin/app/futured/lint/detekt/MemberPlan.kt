package app.futured.lint.detekt

import app.futured.lint.detekt.layout.OverloadPlace
import app.futured.lint.detekt.layout.Region
import app.futured.lint.detekt.layout.RegionContentProblem
import app.futured.lint.detekt.layout.Regions
import app.futured.lint.detekt.layout.SeparatedOverload
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.psiUtil.startOffset
import org.jetbrains.kotlin.psi.psiUtil.startOffsetSkippingComments

/**
 * Where everything goes that moves in one class, before any text says so.
 *
 * It measures against the members that stay. What goes to the same place gets one order, and each fix names the others that
 * belong between it and the member that stays. So all fixes of a report lead to one result, in whatever order somebody applies them.
 *
 * The functions in no section, [unplaced], are mostly overrides of interfaces outside their region. This rule does not report them,
 * but the regions they will get stand between the public functions and the internal ones, so nothing is sent to their wrong side.
 * Of some nobody knows the owner. Only [interfaceOverrides] are sure to belong in the region of an interface,
 * so a fix speaks of those only.
 *
 * The members that are [ignored], because the check of their section is off, have no place, but a region that holds one is not empty.
 */
internal class MemberPlan(
    private val moves: ClassMoves,
    private val regions: Regions,
    private val checks: LayoutChecks,
    private val separated: List<SeparatedOverload>,
    private val content: List<RegionContentProblem>,
    private val unplaced: List<KtNamedFunction>,
    private val interfaceOverrides: List<KtNamedFunction>,
    private val ignored: List<KtDeclaration>,
    private val overloads: Overloads,
    private val entryPoint: KtNamedFunction?,
) {
    private val arrangement = moves.arrangement

    /** The properties and constructors that move up, if any. */
    val raised = RaisedInitialization(moves)

    /** The functions that leave a region because it holds those of another section. */
    private val outsiders: List<KtNamedFunction> =
        content.filter { it.kind == RegionContentProblem.Kind.OTHER_BAND }.map { it.function }

    /** What stays, in its final order. */
    private val staying: List<Member>

    private val movingRegions: List<Region>

    private val movers: List<Traveller>

    /** The [movers], and what makes room for them. */
    private val travellers: List<Traveller>

    private val anchors: Anchors
    private val travellerOrder: TravellerOrder

    init {
        val inPlace = raised.inPlace()
        val moving = moves.all.map { it.member }.filter { it !in inPlace }
        movingRegions = moving.mapNotNull { it.region }

        val joining = moving.mapNotNull { joinedPlaceOf(it) }
        val leaving = (separated.flatMap { it.place.leaving } + joining.flatMap { it.leaving } + outsiders).distinct()
        val movingFunctions = moving.filter { it.region == null }.flatMap { it.functions }
        val leavingFunctions = (separated.flatMap { it.moving } + leaving).toSet()
        staying = inPlace.filter { member ->
            if (member.region == null) member.main !in leavingFunctions else member.stayingFunctions.any { it !in leavingFunctions }
        }
        val displaced = inPlace - staying.toSet()
        anchors = Anchors(moves, regions, raised, staying, displaced, movingRegions, outsiders, unplaced, ignored, overloads)
        travellerOrder = TravellerOrder(arrangement, staying, overloads)

        val members = moving.map { member ->
            val isDown = moves.all.first { it.member == member }.isDown
            Traveller(member.declarations, member.region, member.section, member.offset, isDown).also { traveller ->
                traveller.anchor = joinedPlaceOf(member)?.let { anchors.anchorAt(it) } ?: anchors.anchorFor(traveller)
            }
        }
        val functions = leaving.filter { it !in movingFunctions }.map { function ->
            Traveller(
                listOf(function),
                null,
                checks.placeOf(Section.INTERNAL_OR_PROTECTED),
                function.startOffsetSkippingComments,
                isDown = false,
                isLeaving = true,
            )
                .also { it.anchor = overloadPlaceOutside(function)?.let { place -> anchors.anchorAt(place) } ?: anchors.anchorFor(it) }
        }
        val entry = listOfNotNull(entryPoint).map { function ->
            Traveller(listOf(function), null, Section.ENTRY_POINT, function.startOffsetSkippingComments, isDown = false)
                .also { it.anchor = anchors.anchorFor(it) }
        }
        val runs = separated.mapNotNull { problem -> joinedRun(problem, members) }
        val all = members + functions + entry + runs
        all.forEach { leaveSharedRegion(it, all) }
        movers = all
        travellers = all + makingRoom(all)
    }

    /** The [ignored] members that never move, not even with the region around them, because that could change the initialization. */
    val stayingBehind: List<KtDeclaration> = ignored.filterNot { it is KtClassOrObject }

    /** The private helpers that go below another function of their region, with that function. */
    val helpers: Map<KtNamedFunction, KtNamedFunction> =
        content.filter { it.kind == RegionContentProblem.Kind.STARTS_WITH_HELPER }.flatMap { problem ->
            problem.functions.map { it to operationIn(problem) }
        }.toMap()

    /** The regions that hold nothing after all fixes. */
    val emptied: List<Region> by lazy(LazyThreadSafetyMode.NONE) {
        val moving = travellers.filter { it.region == null }.flatMap { traveller ->
            traveller.declarations.map { it to traveller.anchor.target }
        }
        val joining = separated.flatMap { problem ->
            problem.moving.map { it to (problem.place.region ?: problem.overload) } + problem.place.leaving.map { it to null }
        }
        val helpers = content.filter { it.kind == RegionContentProblem.Kind.STARTS_WITH_HELPER }
            .flatMap { problem -> problem.functions.map { it to problem.anchor } }
        val leftBehind = arrangement.members.filter { member -> member.region == null && movingRegions.any { member.first in it } }
            .map { it.first to null } + stayingBehind.filter { declaration -> movingRegions.any { declaration in it } }.map { it to null }
        val departures = (leftBehind + helpers + joining + moving + raised.all().map { it to null }).toMap()
        val declarations = arrangement.members.flatMap { it.declarations } + unplaced + ignored

        /** What goes next to something in the same region leaves with it, or stays with it. */
        fun leaves(declaration: KtDeclaration, region: Region, seen: Set<KtDeclaration> = emptySet()): Boolean {
            val target = departures[declaration] as? KtDeclaration
            return declaration in departures && declaration !in seen &&
                (target == null || target !in region || leaves(target, region, seen + declaration))
        }

        regions.roots.flatMap { withNested(it) }.filter { region ->
            val inside = declarations.filter { it in region }
            inside.isNotEmpty() && inside.all { leaves(it, region) }
        }
    }

    /** Where [member] goes. Null when it stays, because its functions move inside it or the properties move instead. */
    fun placeOf(member: Member): MemberPlace? = movers.find { it.first == member.first && it.region == member.region }?.let { placeOf(it) }

    /** Where a [function] goes that leaves its region or its overloads. */
    fun placeOf(
        function: KtNamedFunction,
    ): MemberPlace? = travellers.find { it.region == null && function in it.declarations }?.let { placeOf(it) }

    private fun placeOf(traveller: Traveller): MemberPlace {
        val anchor = traveller.anchor
        val group = travellers.filter { anchor.gap >= 0 && it.anchor.isNextTo(anchor) }
            .let { group -> group.sortedWith(travellerOrder.orderOf(group, anchor.isAbove)) }
        val index = group.indexOf(traveller)
        val others = group.filter { it != traveller && travellerOrder.isRelevant(it, traveller, group) }
        val leaving = leavingFor(traveller).map { it.first }
        val between = others.filter { if (anchor.isAbove) group.indexOf(it) > index else group.indexOf(it) < index }
        return MemberPlace(
            anchor,
            traveller.section,
            between,
            if (anchor.target == null) others - between.toSet() else emptyList(),
            isDirect = anchor.closeness != 0 || others.any { !it.isMakingRoom || it.first !in leaving } ||
                moves.all.any { it.isInRegion && anchor.target in listOf(it.anchor.first, moves.regionsToPass(it).firstOrNull()) },
            isLast = if (anchor.isAbove) others.none { group.indexOf(it) < index } else others.none { group.indexOf(it) > index },
            leaving,
            anchors.beyondAnchor(anchor, traveller),
            passes(traveller),
        )
    }

    /** What goes directly above [region]. The properties in the region have to leave it then, because they belong above all of that. */
    fun goingAbove(region: Region): List<Traveller> =
        travellers.filter { it.anchor.target == region && it.anchor.isAbove && it.section > Section.INITIALIZATION }
            .let { group -> group.sortedWith(travellerOrder.orderOf(group, isAbove = true)) }

    /** The function that the helpers at the start of a region go below. It is still there after all fixes, if possible. */
    fun operationIn(problem: RegionContentProblem): KtNamedFunction {
        val inside = arrangement.members.flatMap { it.functions }.filter { it in problem.region && it !in problem.functions }
            .filter { !it.hasModifier(KtTokens.PRIVATE_KEYWORD) }
        return (listOf(problem.anchor) + inside).find { function ->
            separated.none { function in it.moving || function in it.place.leaving } && function !in outsiders
        } ?: problem.anchor
    }

    /** What goes directly below [target], the last property of a region or a smaller region around it, above its functions. */
    fun goingBelow(target: Any, section: Section): List<Traveller> =
        travellers.filter { it.anchor.target == target && !it.anchor.isAbove && it.section < section }.sortedBy { it.offset }

    /** The [functions] that join their overloads, with the helpers above them that have to follow them. */
    fun withHelpers(functions: List<KtNamedFunction>): List<KtNamedFunction> =
        functions + helpers.filter { (helper, operation) -> operation in functions && helper !in functions }.keys

    /** The overloads that join [function], when they are not in its place yet. */
    fun joiningTo(function: KtNamedFunction): List<KtNamedFunction> =
        separated.filter { it.overload == function }.flatMap { it.moving - it.place.leaving.toSet() } +
            moves.all.filter { joinedPlaceOf(it.member)?.overload == function }.flatMap { it.member.functions }

    /** The problem that says where [function] goes to join its overloads. */
    fun separationOf(function: KtNamedFunction): SeparatedOverload? = separated.find { function in it.moving }

    fun isOutsider(function: KtNamedFunction) = function in outsiders

    /** The overloads that [member] has to join, when all of them are out of place. */
    fun joiningOf(member: Member): SeparatedOverload? =
        separated.find { member.region == null && member.first in it.moving }?.takeIf { !isTravelling(it.moving) }

    /** Whether [functions] join overloads that are out of place too, so that all go to the same place. */
    fun isTravelling(functions: List<KtNamedFunction>): Boolean =
        functions.isNotEmpty() && travellers.any { it.region == null && it.anchor.closeness == 0 && functions.first() in it.declarations }

    /** The place of [member] next to its overloads. When the overload there has to join another one, both go to that one. */
    fun joinedPlaceOf(member: Member): OverloadPlace? {
        val place = moves.overloadPlaceOf(member) ?: return null
        return separationOf(place.overload)?.takeIf { place.leaving.isEmpty() }?.place ?: place
    }

    /** The place next to overloads that a [function] can go to when it leaves its region. */
    private fun overloadPlaceOutside(function: KtNamedFunction): OverloadPlace? =
        overloads.placeOutside(arrangement.inPlace.mapNotNull { it.block }, function)

    private fun withNested(region: Region): List<Region> = region.nested.flatMap { withNested(it) } + region

    /** Overloads that are all out of place go to the place of the one that the others join. */
    private fun joinedRun(problem: SeparatedOverload, members: List<Traveller>): Traveller? {
        val moving = members.filter { it.region == null && it.first in problem.moving }
        val home = members.find { it.region == null && problem.overload in it.declarations }
        if (moving.isNotEmpty()) {
            moving.forEach { it.anchor = home?.anchor ?: anchors.anchorAt(problem.place) }
            return null
        }
        if (home != null) return Traveller(problem.moving, null, home.section, home.offset, home.isDown).also { it.anchor = home.anchor }
        return Traveller(problem.moving, null, checks.placeOf(Section.PUBLIC), problem.function.startOffsetSkippingComments, isDown = true)
            .also { it.anchor = anchors.anchorAt(problem.place) }.takeIf { it.anchor.gap >= 0 }
    }

    /** A type that goes below a property in its region leaves the region when something else has to go between the two. */
    private fun leaveSharedRegion(traveller: Traveller, all: List<Traveller>) {
        if (traveller.region != null || traveller.anchor.closeness != 0) return
        val target = traveller.anchor.target ?: return
        val region = all.filter { it != traveller }.mapNotNull { it.anchor.target as? Region }.find { region ->
            traveller.first in region && region != target && anchors.offsetOf(target) in region.start.startOffset..region.end.startOffset
        } ?: return
        val member = staying.first { it.first in region }
        traveller.anchor = anchors.anchorAt(region, isAbove = moves.sectionOf(region, member) > traveller.section)
    }

    /** What stays in place, but leaves its region so that something else can go next to the region. */
    private fun makingRoom(all: List<Traveller>): List<Traveller> = all.flatMap { traveller ->
        leavingFor(traveller).map { member ->
            Traveller(member.declarations, null, member.section, member.offset, isDown = true, isMakingRoom = true)
                .also { it.anchor = traveller.anchor }
        }
    }.distinctBy { it.first }

    private fun leavingFor(traveller: Traveller): List<Member> {
        val region = (traveller.anchor.target as? Region)?.takeIf { traveller.anchor.closeness == 0 } ?: return emptyList()
        return anchors.leavingFrom(region, traveller.anchor.isAbove, traveller)
    }

    /** Whether it moves past overrides of interfaces that stand on its right side now. Their regions will be on that side again. */
    private fun passes(traveller: Traveller): Boolean {
        val target = traveller.anchor.target ?: return false
        val to = anchors.offsetOf(target)
        val isUp = to < traveller.offset
        val isWrong = if (isUp) traveller.section > Section.INTERFACES else traveller.section < Section.INTERFACES
        return isWrong && traveller.section != Section.ENTRY_POINT &&
            interfaceOverrides.any { it.startOffsetSkippingComments in minOf(to, traveller.offset)..maxOf(to, traveller.offset) }
    }
}

/** Something that moves: a member, a function that leaves its region, or a whole [region]. */
internal class Traveller(
    val declarations: List<KtDeclaration>,
    val region: Region?,
    val section: Section,
    val offset: Int,
    val isDown: Boolean,
    /** Whether it leaves its region or its overloads. */
    val isLeaving: Boolean = false,
    /** Whether it has no finding of its own, see [MemberPlan]. */
    val isMakingRoom: Boolean = false,
) {
    val first = declarations.first()
    lateinit var anchor: Anchor
}

/** The place of one thing next to its [anchor], with the [others] that belong between the two. */
internal class MemberPlace(
    val anchor: Anchor,
    val section: Section,
    val others: List<Traveller>,
    /** The others beyond it, when it goes to the end of the class and nothing else marks the place. */
    val following: List<Traveller>,
    /** Whether more goes to the same place, so that only the exact one is right. */
    val isDirect: Boolean,
    /** Whether nothing that goes to the same place belongs beyond it. */
    val isLast: Boolean,
    /** What makes room, see [MemberPlan]. */
    val leaving: List<KtDeclaration>,
    /** Others to go beyond, which are still there when somebody applies this fix before theirs. */
    val beyond: List<Any>,
    val passesOverrides: Boolean,
)
