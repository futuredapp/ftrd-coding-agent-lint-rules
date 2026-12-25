package app.futured.lint.detekt

import app.futured.lint.detekt.layout.DirectInterface
import app.futured.lint.detekt.layout.FunctionBand
import app.futured.lint.detekt.layout.FunctionBlock
import app.futured.lint.detekt.layout.FunctionOrder
import app.futured.lint.detekt.layout.Region
import app.futured.lint.detekt.layout.callableName
import app.futured.lint.detekt.layout.inOrder
import app.futured.lint.detekt.layout.label
import app.futured.lint.detekt.layout.overloadKey
import org.jetbrains.kotlin.psi.KtClassBody
import org.jetbrains.kotlin.psi.KtClassInitializer
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtEnumEntry
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtObjectDeclaration
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtSecondaryConstructor
import org.jetbrains.kotlin.psi.KtTypeAlias
import org.jetbrains.kotlin.psi.psiUtil.startOffset
import org.jetbrains.kotlin.psi.psiUtil.startOffsetSkippingComments

/**
 * Finds the place of each region and function that moves in a class, so that [ClassMemberOrder] has no finding about it.
 *
 * It measures against the members that stay. What goes to the same place gets one order, and each text names the others that
 * belong between it and the member that stays. So the result is the same in whatever order somebody follows the texts.
 */
internal class InterfaceRegionPlaces(
    private val body: KtClassBody,
    private val groups: InterfaceGroups,
    private val plan: InterfacePlan,
    private val names: InterfaceRegionNames,
) {
    private val functionOrder = functionOrder()
    private val rootHomes = groups.homes.values.filter { !it.isNested }
        // To the other rule, private helpers alone are private functions, whatever their region is called.
        .filter { it.holdsOverrides || plan.incomingTo(it.contract).isNotEmpty() || it in plan.movingGroups.values }
        .sortedBy { offsetOf(it.region) }

    /** The regions of the interfaces directly in the class body that break the order of the header, as few as possible. */
    val outOfOrder: List<Home>

    /** The functions that belong to no interface, by their place. */
    private val ownBlocks: List<FunctionBlock>

    /** Below what always stands first. */
    private val top = Anchor(null, if (body.declarations.any { it is KtEnumEntry }) Side.ENTRIES else Side.TOP)

    /** The regions with a place in the order. One with only overrides that need no region has none once it has another name. */
    val movable: Set<Region> = rootHomes.map { it.region }.toSet() + groups.misnamed.keys.filter { bandIn(it) != null }

    /** The members that stay where they are, in their order. */
    private val staying: List<Item>
    private val movers: List<Mover>

    init {
        val certain = rootHomes.filter { it.isNamed && it.holdsOverrides }
        val sorted = inOrder(certain) { rankOf(it.contract) }
        outOfOrder = certain - sorted.toSet()

        val interfaceRegions = rootHomes.map { it.region }.toSet() + groups.duplicates.keys + groups.strays.keys + groups.misnamed.keys
        ownBlocks = functionOrder.blocks.filter { it.region !in interfaceRegions }.map { block ->
            // What leaves a region is no neighbor in it.
            if (block.region == null) block else FunctionBlock(block.band, block.region, block.functions.filter { it !in plan.leaving })
        }
        val blocks = ownBlocks.map { Item(rankOf(it.band), it.main.offset, it.first, it.functions.last(), it.region) }
        val withoutFunctions = body.declarations.mapNotNull { declaration ->
            rankOf(declaration)?.let { Item(it, declaration.offset, declaration) }
        }
        val homes = sorted.map { itemOf(it.region, rankOf(it.contract)) }
        val placed = inPlaceOf(blocks + withoutFunctions + homes)
        // A region of an interface goes next to the others, also where those have to move together.
        val certainlyInPlace = (placed + homes.filter { it !in placed }).sortedBy { it.offset }

        // These could stay: regions with a wrong name or without an override yet, and overrides that only need markers.
        val tentative = (rootHomes - certain.toSet()).map { itemOf(it.region, rankOf(it.contract)) } +
            groups.misnamed.keys.mapNotNull { region -> bandIn(region)?.let { itemOf(region, rankOf(it)) } }
        var runs = plan.missing.mapNotNull { runOf(it) }
        while (true) {
            val items = arrange(certainlyInPlace, tentative + runs)
            val moving = moversAround(items)
            // Nothing can go next to markers that are not there yet. Then those functions move too.
            val anchors = moving.mapNotNull { it.anchor.item }.filter { it.run != null }
            if (anchors.isEmpty()) {
                staying = items
                movers = moving
                break
            }
            runs = runs - anchors.toSet()
        }
    }

    /** The properties and types that do not stay in their region, whichever fix says so. */
    val leavers: Set<KtDeclaration> by lazy(LazyThreadSafetyMode.NONE) {
        val regions = movers.map { it.what }.filterIsInstance<Region>()
        val beside = staying.mapNotNull { it.region }.filter { it in movable }.flatMap { placesBeside(it) }.flatMap { it.first }
        (movers.flatMap { leavingFor(it) } + regions.flatMap { body.othersIn(it) } + beside).toSet()
    }

    /** Whether new markers can go around the overrides of [contract] where they stand. */
    fun canWrap(contract: DirectInterface): Boolean = staying.any { it.run == contract }

    /** Whether [region] can stay where it is, with the name and the content it gets. */
    fun staysInPlace(region: Region): Boolean = staying.any { it.region == region }

    /** Where the new region of an interface goes. */
    fun placeOf(contract: DirectInterface): Place = placeOf(contract as Any, listOf("the new region"))

    /** Where [region] goes. [shown] is how the message calls it. */
    fun placeOf(region: Region, shown: String): Place = placeOf(region as Any, listOf(shown))

    /** Where a function goes when it leaves the region of an interface. One of the class goes next to its overloads, when it has some. */
    fun placeOf(function: KtNamedFunction): Place = placeOf(function as Any, movers.first { it.what == function }.shown)

    private fun placeOf(what: Any, shown: List<String>): Place {
        val mover = movers.first { it.what == what }
        val anchor = mover.anchor
        val others = movers.filter { it.anchor.target == anchor.target && it.anchor.side == anchor.side }.sortedWith(MOVER_ORDER)
        val (above, below) = others.take(others.indexOf(mover)) to others.drop(others.indexOf(mover) + 1)
        val next = anchor.side.text + when (val target = anchor.target) {
            is Region -> " ${names.shown(target)}"
            is KtDeclaration -> " ${names.shown(target)}"
            else -> ""
        }
        val between = if (anchor.side.isAbove) {
            names.before(below.flatMap { it.shown })
        } else {
            names.after(above.flatMap { it.shown })
        }
        val region = anchor.target as? Region ?: return Place(next + between)
        val leaving = leavingFor(mover)
        return if (leaving.isEmpty()) {
            Place(next + between)
        } else {
            val moved = shown + (if (anchor.side.isAbove) above else below).flatMap { it.shown }
            val side = "to the other side of ${names.listed(moved)}"
            Place("$next$between, and move ${names.shown(leaving)} out of ${names.shown(region)}, $side", leaving)
        }
    }

    /** The places of what stands in [region], but on the wrong side of its functions, when that region stays. */
    fun placesBeside(region: Region): List<Pair<List<KtDeclaration>, String>> {
        val item = staying.first { it.region == region }
        val functions = plan.stayingIn(region).ifEmpty { groups.contentOf(region) }
        val (above, below) = body.othersIn(region).filter { rankOf(it) != null }.partition { checkNotNull(rankOf(it)) < item.rank }
        fun neighbors(
            side: Side,
        ) = movers.filter { it.anchor.target == region && it.anchor.side == side }.sortedWith(MOVER_ORDER).flatMap { it.shown }
        return listOfNotNull(
            // All of them, because properties keep their order.
            (above to "directly above it${names.before(neighbors(Side.ABOVE))}").takeIf {
                above.any { it.offset > functions.first().offset }
            },
            (below to "directly below it${names.after(neighbors(Side.BELOW))}").takeIf {
                below.any { it.offset < functions.last().offset }
            },
        )
    }

    /** What has to leave the region next to the place of [mover], because it belongs on the other side of the mover. */
    private fun leavingFor(mover: Mover): List<KtDeclaration> {
        // A region that moves away leaves them behind anyway.
        val region = (mover.anchor.target as? Region)?.takeIf { target -> movers.none { it.what == target } } ?: return emptyList()
        return staying.filter { it.region == null && it.first in region }
            .filter { if (mover.anchor.side.isAbove) it.rank <= mover.rank else it.rank > mover.rank }.map { it.first }
            .filter { body.canLeave(it, region) }
    }

    /** With [leaver], its own band counts, as it does once the function has left its region. */
    private fun functionOrder(leaver: KtNamedFunction? = null) = FunctionOrder(groups.functions, groups.regions) { function ->
        when {
            function == leaver -> groups.contracts.bandOf(function)

            function in plan.leaving -> null

            else -> groups.ownBandOf(function)
                .takeIf { it == FunctionBand.PRIVATE || groups.nested.keys.none { region -> function in region } }
        }
    }

    /** [certain] and those of [tentative] that fit between them, as many as possible. */
    private fun arrange(certain: List<Item>, tentative: List<Item>): List<Item> {
        // What stands in the region itself can leave it, see [placesBeside].
        val fitting = tentative.filter { item -> certain.none { !item.holds(it) && !item.surrounds(it) && item.isOutOfOrderWith(it) } }
        val chosen = inOrder(fitting.sortedBy { it.offset }) { it.rank }
        val items = certain.filter { item -> chosen.none { it.holds(item) } } + chosen
        val around = items.associateWith { item -> items.find { it.surrounds(item) } }
        return items.sortedWith(
            compareBy({
                (around[it] ?: it).offset
            }, { item -> around[item]?.let { item.rank.compareTo(it.rank) } ?: 0 }, { it.offset }),
        )
    }

    private fun moversAround(items: List<Item>): List<Mover> {
        fun mover(what: Any, rank: Int, shown: String, region: Region? = null) =
            Mover(what, rank, listOf(shown), anchorFor(rank, items, region))

        val newRegions = plan.missing.filter { contract -> items.none { it.run == contract } }
            .map { mover(it, rankOf(it), "the new region `${groups.nameOf(it)}`") }
        val homes = groups.homes.values.filter { home -> (home.isNested || home in rootHomes) && items.none { it.region == home.region } }
            .map { mover(it.region, rankOf(it.contract), names.shown(it.region), it.region) }
        val misnamed = groups.misnamed.keys.filter { region -> items.none { it.region == region } }
            .mapNotNull { region -> bandIn(region)?.let { mover(region, rankOf(it), names.shown(region), region) } }
        val blocks = ownBlocks.filter { block -> items.any { it.first == block.first } }
        val clusters = plan.foreign.map { it.overloadKey }
        val functions = plan.foreign.map { function ->
            val rank = rankOf(checkNotNull(groups.contracts.bandOf(function)))
            val cluster = clusters.indexOf(function.overloadKey) * plan.foreign.size + plan.foreign.indexOf(function)
            val overload = functionOrder(leaver = function).placeOutside(blocks, function)
            val anchor = overload?.let { Anchor(it.overload, if (it.goesBelow) Side.BELOW else Side.ABOVE) }
                ?: anchorFor(rank, items, moving = null)
            // Overloads of the neighbor come before anything else that goes there.
            val region = anchor.target as? Region
            val isNextToOverload = overload != null ||
                (
                    region != null && anchor.item?.rank == rank &&
                        groups.functions.any { it in region && it !in plan.foreign && it.overloadKey == function.overloadKey }
                    )
            val closeness = if (!isNextToOverload) {
                0
            } else if (anchor.side.isAbove) {
                1
            } else {
                -1
            }
            Mover(function, rank, listOf(names.shown(function)), anchor, cluster, closeness)
        }
        return newRegions + homes + misnamed + functions + plan.loose.map { looseMover(it, items) }
    }

    /**
     * An override that needs no region goes next to the regions of the interfaces. With helpers it goes above the private functions,
     * because outside a region the other rule wants the helpers there, and the override may stand anywhere.
     */
    private fun looseMover(function: KtNamedFunction, items: List<Item>): Mover {
        val moving = plan.blockOf(function).functions
        val rank = if (moving.size > 1) ABOVE_PRIVATE else rankOf(checkNotNull(groups.ownerOf(function)))
        val next = items.firstOrNull { it.rank > ABOVE_PRIVATE }?.takeIf { !isLeftBehind(it, items) }
        val anchor = when {
            // A type in the region of earlier functions has to make room below that region.
            moving.size == 1 || (next != null && items.any { it.surrounds(next) && it.rank < rank }) ->
                anchorFor(rank, items, moving = null)

            next == null -> Anchor(null, Side.END)

            else -> anchorAt(next, items, moving = null, isAbove = true, rank)
        }
        return Mover(function, rank, moving.map { names.shown(it) }, anchor)
    }

    /** What something with this [rank] goes next to: the last member before it, or else the first one after it. */
    private fun anchorFor(rank: Int, items: List<Item>, moving: Region?): Anchor {
        val neighbors = if (rank.isOfInterface()) items.filter { it.rank.isOfInterface() }.ifEmpty { items } else items
        val before = neighbors.lastOrNull { it.rank <= rank }
        val after = neighbors.firstOrNull { it.rank > rank }
        return when {
            before == null -> anchorAbove(after?.takeIf { !isLeftBehind(it, items) }, items, moving, rank) ?: top
            isLeftBehind(before, items) -> anchorAbove(after, items, moving, rank) ?: Anchor(null, Side.END)
            else -> anchorAt(before, items, moving, isAbove = false, rank)
        }
    }

    private fun anchorAbove(item: Item?, items: List<Item>, moving: Region?, rank: Int): Anchor? =
        item?.let { anchorAt(it, items, moving, isAbove = true, rank) }

    /** Whether the region around [item] moves without it. Then a place next to that region is soon no place next to [item]. */
    private fun isLeftBehind(item: Item, items: List<Item>): Boolean {
        val region = groups.regions.pathTo(item.first).firstOrNull()
        return item.region == null && region in movable && items.none { it.region == region }
    }

    private fun anchorAt(item: Item, items: List<Item>, moving: Region?, isAbove: Boolean, rank: Int): Anchor {
        val region = item.region ?: groups.regions.pathTo(item.first).firstOrNull().takeIf { it != moving && item.run == null }
            ?: return Anchor(if (isAbove) item.first else item.last, if (isAbove) Side.ABOVE else Side.BELOW, item)
        // The functions of a region stay together, so when they come later than what moves, the whole region does.
        val isInLaterRegion = items.any { it.region == region && it.rank > rank }
        return Anchor(region, if (isAbove || isInLaterRegion) Side.ABOVE else Side.BELOW, item)
    }

    /** The overrides of a [contract] without a region, when they stand together and in order, with nothing but private helpers between. */
    private fun runOf(contract: DirectInterface): Item? {
        val overrides = groups.contracts.overridesOf(contract)
        val (first, last) = overrides.first() to overrides.last()
        val run = body.declarations.dropWhile { it != first }.let { it.take(it.indexOf(last) + 1) }.filterIsInstance<KtNamedFunction>()
        val isTogether = run.zipWithNext().all { (a, b) -> groups.regions.areAdjacent(a, b) } &&
            run.all { groups.regions.pathTo(it).isEmpty() && (it in overrides || it.isPrivate()) }
        val blocks = overrides.map { Block(it, listOf(it)) }
        return Item(rankOf(contract), first.offset, first, last, run = contract)
            .takeIf { isTogether && plan.order.arrange(blocks).fixed.size == blocks.size }
    }

    private fun bandIn(region: Region): FunctionBand? =
        groups.contentOf(region).filter { groups.isOwn(it) }.mapNotNull { groups.contracts.bandOf(it) }.minOrNull()

    /** The same for all interfaces when their regions may have any order. */
    private fun rankOf(contract: DirectInterface): Int =
        INTERFACES + if (groups.switches.checkRegionOrder) groups.contracts.interfaces.indexOf(contract) else 0

    private fun rankOf(band: FunctionBand): Int = when (band) {
        FunctionBand.PUBLIC -> PUBLIC
        FunctionBand.INTERNAL_OR_PROTECTED -> INTERNAL_OR_PROTECTED
        FunctionBand.PRIVATE -> PRIVATE
    }

    private fun rankOf(declaration: KtDeclaration): Int? = when (declaration) {
        is KtProperty, is KtClassInitializer -> INITIALIZATION
        is KtSecondaryConstructor -> CONSTRUCTORS
        is KtNamedFunction, is KtEnumEntry, is KtTypeAlias -> null
        is KtObjectDeclaration -> if (declaration.isCompanion()) COMPANION else NESTED_TYPES
        else -> NESTED_TYPES
    }

    private fun Int.isOfInterface() = this in INTERFACES until INTERNAL_OR_PROTECTED

    /** Properties and `init` blocks never move, so a function above the last one is out of place. */
    private fun inPlaceOf(items: List<Item>): List<Item> {
        val (initialization, rest) = items.sortedBy { it.offset }.partition { it.rank == INITIALIZATION }
        val last = initialization.lastOrNull()
        return initialization + inOrder(rest.filter { last == null || it.offset > last.offset }) { it.rank }
    }

    private fun itemOf(region: Region, rank: Int): Item {
        val content = groups.contentOf(region)
        return Item(rank, offsetOf(region), content.first(), content.last(), region)
    }

    private fun offsetOf(region: Region): Int = groups.functions.first { it in region }.offset

    /**
     * A member with its place in the order of [ClassMemberOrder]. [region] is set when it is all functions of that region,
     * [run] when it is the overrides of that interface, without markers.
     */
    private class Item(
        val rank: Int,
        val offset: Int,
        val first: KtDeclaration,
        val last: KtDeclaration = first,
        val region: Region? = null,
        val run: DirectInterface? = null,
    ) {
        /** Whether [other] is a private helper between the overrides of this [run]. */
        fun holds(other: Item) = run != null && other.offset in offset..last.offset

        /** Whether [other] is a property or a type in this [region]. */
        fun surrounds(other: Item) = region != null && other.region == null && other.first in region

        fun isOutOfOrderWith(other: Item) = if (other.offset < offset) other.rank > rank else other.rank < rank
    }

    private enum class Side(
        val text: String,
        val isAbove: Boolean = false,
    ) {
        BELOW("directly below"),
        ABOVE("directly above", isAbove = true),
        TOP("to the top of the class"),
        ENTRIES("directly below the enum entries"),
        END("to the end of the class", isAbove = true),
    }

    /** The region or member to go next to. Null for the top and the end. */
    private class Anchor(
        val target: Any?,
        val side: Side,
        val item: Item? = null,
    )

    /** A region, a function or, for a new region, an interface that moves. */
    private class Mover(
        val what: Any,
        val rank: Int,
        /** How the texts call it. An override that needs no region takes its helpers along. */
        val shown: List<String>,
        val anchor: Anchor,
        val cluster: Int = 0,
        /** Negative at the top and positive at the bottom of all that goes to the same place. */
        val closeness: Int = 0,
    )

    private companion object {
        const val INITIALIZATION = 0
        const val CONSTRUCTORS = 1
        const val PUBLIC = 2

        /** Plus the position of the interface in the header. */
        const val INTERFACES = 1_000
        const val INTERNAL_OR_PROTECTED = 10_000
        const val ABOVE_PRIVATE = 10_001
        const val PRIVATE = 10_002
        const val NESTED_TYPES = 10_003
        const val COMPANION = 10_004

        /** Overloads that go to the same place stand together there. */
        val MOVER_ORDER = compareBy<Mover>({ it.closeness }, { it.rank }, { it.cluster })
    }
}

/** How the messages call the members and regions of one class. */
internal class InterfaceRegionNames(
    private val body: KtClassBody,
    private val groups: InterfaceGroups,
) {
    private val overloadedNames = groups.functions.groupingBy { it.name }.eachCount().filterValues { it > 1 }.keys
    private val finalInitializer = body.declarations.lastOrNull { it is KtClassInitializer }
    private val hasOneConstructor = body.declarations.count { it is KtSecondaryConstructor } == 1

    fun shown(declaration: KtDeclaration): String = when {
        // The parameter types only where the class has overloads, because the name alone is easier to read.
        declaration is KtNamedFunction ->
            if (declaration.name in overloadedNames) "`${declaration.label}`" else "`${declaration.callableName}()`"

        declaration is KtClassInitializer -> if (declaration == finalInitializer) "the final `init` block" else "the `init` block"

        declaration is KtSecondaryConstructor -> if (hasOneConstructor) "the secondary constructor" else "`${declaration.label}`"

        declaration is KtObjectDeclaration && declaration.isCompanion() -> "the companion object"

        else -> "`${declaration.name}`"
    }

    fun shown(region: Region): String = groups.regions.shown(region, startOf(region)?.let { shown(it) })

    fun shown(declarations: List<KtDeclaration>): String = listed(declarations.map { shown(it) })

    fun listed(names: List<String>): String =
        if (names.size < 2) names.joinToString() else names.dropLast(1).joinToString() + " and " + names.last()

    /** Names the [others] that go to the same place and belong above this one there. */
    fun after(others: List<String>): String = between("after", others)

    /** Names the [others] that go to the same place and belong below this one there. */
    fun before(others: List<String>): String = between("before", others)

    private fun between(word: String, others: List<String>): String =
        if (others.isEmpty()) "" else ", $word ${listed(others)}, which also ${if (others.size == 1) "goes" else "go"} there"

    private fun startOf(region: Region) = groups.functions.find { it in region } ?: body.declarations.find { it in region }
}

/** Where something goes. [leaving] has to make room for it, and leaves the region next to it. */
internal class Place(
    private val text: String,
    val leaving: List<KtDeclaration> = emptyList(),
) {
    override fun toString() = text
}

/**
 * Whether [member] can leave the [region] it stands in. A property or `init` block can't when another one follows below the region:
 * [ClassMemberOrder] then moves the functions of the region below that one, and it would go along and run too late.
 */
internal fun KtClassBody.canLeave(member: KtDeclaration, region: Region): Boolean =
    !member.isState() || declarations.none { it.isState() && it.offset > region.end.startOffset }

private fun KtDeclaration.isState() = this is KtProperty || this is KtClassInitializer

private val KtDeclaration.offset: Int get() = startOffsetSkippingComments
