package app.futured.lint.detekt

import app.futured.lint.detekt.layout.DirectInterface
import app.futured.lint.detekt.layout.FunctionBand
import app.futured.lint.detekt.layout.FunctionBlock
import app.futured.lint.detekt.layout.FunctionOrder
import app.futured.lint.detekt.layout.Region
import app.futured.lint.detekt.layout.callableName
import app.futured.lint.detekt.layout.inOrder
import app.futured.lint.detekt.layout.label
import org.jetbrains.kotlin.psi.KtClassBody
import org.jetbrains.kotlin.psi.KtClassInitializer
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtEnumEntry
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtObjectDeclaration
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtSecondaryConstructor
import org.jetbrains.kotlin.psi.KtTypeAlias
import org.jetbrains.kotlin.psi.psiUtil.startOffsetSkippingComments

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

    fun shown(region: Region): String {
        val start = groups.functions.find { it in region } ?: body.declarations.find { it in region }
        return "the region `${region.name}`" +
            if (start != null && groups.regions.hasTwin(region)) " that starts with ${shown(start)}" else ""
    }

    fun shown(declarations: List<KtDeclaration>): String = listed(declarations.map { shown(it) })

    fun listed(names: List<String>): String =
        if (names.size < 2) names.joinToString() else names.dropLast(1).joinToString() + " and " + names.last()
}

/** Where something goes. [leaving] has to make room for it, and leaves the region next to it. */
internal class Place(
    private val text: String,
    val leaving: List<KtDeclaration> = emptyList(),
) {
    override fun toString() = text
}

/**
 * Finds the place of a region or function in a class, so that [ClassMemberOrder] has no finding about it.
 * It measures against the members that are in their place already, so one that is out of place attracts no other.
 */
internal class InterfaceRegionPlaces(
    private val body: KtClassBody,
    private val groups: InterfaceGroups,
    private val names: InterfaceRegionNames,
) {
    private val order = FunctionOrder(groups.functions, groups.regions) { function ->
        groups.ownBandOf(function).takeIf { it == FunctionBand.PRIVATE || groups.nested.keys.none { region -> function in region } }
    }

    /** The functions that belong to no interface, by their place. */
    private val ownBlocks: List<FunctionBlock>

    /** The regions of the interfaces directly in the class body that break the order of the header, as few as possible. */
    val outOfOrder: List<Home>

    /** For the place of a region among the others. */
    private val inHeaderOrder: List<Item>

    /** For the place of everything else, which goes above or below all regions of the interfaces, whatever their order is. */
    private val inAnyOrder: List<Item>

    init {
        val rootHomes = groups.homes.values.filter { !it.isNested }.sortedBy { offsetOf(it.region) }
            // To the other rule, private helpers alone are private functions, whatever their region is called.
            .filter { it.holdsOverrides }
        val (certain, tentative) = rootHomes.partition { it.isNamed }
        val sorted = inOrder(certain) { rankOf(it.contract) }
        outOfOrder = certain - sorted.toSet()

        val interfaceRegions = rootHomes.map { it.region }.toSet() + groups.duplicates.keys + groups.strays.keys + groups.misnamed.keys
        val lookalikes = groups.regions.roots.filter { it !in interfaceRegions && groups.looksLikeInterface(it) }
        ownBlocks = order.blocks.filter { it.region !in interfaceRegions + lookalikes }
        val blocks = ownBlocks.map { Item(rankOf(it.band), it.main.offset, it.first, it.functions.last(), it.region) }
        val withoutFunctions = body.declarations.mapNotNull { declaration ->
            rankOf(declaration)?.let { Item(it, declaration.offset, declaration) }
        }

        fun arrange(homes: List<Home>, rank: (Home) -> Int): List<Item> {
            val placed = inPlaceOf(blocks + withoutFunctions + homes.map { itemOf(it, rank(it)) }).toMutableList()
            // A region with a wrong name counts only where it already fits, because it may still have to move.
            tentative.forEach { home -> itemOf(home, rank(home)).takeIf { fits(it.rank, it.offset, placed) }?.let { placed += it } }
            // A region of an interface goes next to the others, also where those have to move together.
            return (
                placed + homes.map {
                    itemOf(it, rank(it))
                }.filter { home -> placed.none { it.region == home.region } }
                ).sortedBy { it.offset }
        }
        inHeaderOrder = arrange(sorted) { rankOf(it.contract) }
        val others = lookalikes.map { region ->
            val inside = groups.functions.filter { it in region }
            Item(INTERFACES, inside.first().offset, inside.first(), inside.last(), region)
        }
        inAnyOrder = inPlaceOf(arrange(certain) { INTERFACES } + others).sortedBy { it.offset }
    }

    fun rankOf(contract: DirectInterface): Int = INTERFACES + groups.contracts.interfaces.indexOf(contract)

    fun rankOf(band: FunctionBand): Int = when (band) {
        FunctionBand.PUBLIC -> PUBLIC
        FunctionBand.INTERNAL_OR_PROTECTED -> INTERNAL_OR_PROTECTED
        FunctionBand.PRIVATE -> PRIVATE
    }

    /** Whether a region with this [rank] can stay where it is. */
    fun fits(region: Region, rank: Int): Boolean =
        fits(rank, offsetOf(region), inPlaceFor(rank).filter { it.region != region })

    /** Whether new markers around [run], functions outside every region, stand in the right place. */
    fun fits(run: List<KtNamedFunction>, rank: Int): Boolean =
        fits(rank, run.first().offset, inPlaceFor(rank).filter { it.first !in run })

    /** Where something with this [rank] goes. [moved] is how the message calls it, [moving] the region that moves, if it is one. */
    fun placeOf(rank: Int, moved: String, moving: Region? = null): Place {
        val items = inPlaceFor(rank).filter { moving == null || it.region != moving }
        val anchor = anchorFor(rank, items, moving) ?: return Place(top())
        val side = if (anchor.isAbove) "above" else "below"
        val region = anchor.region
            ?: return Place("directly $side ${names.shown(if (anchor.isAbove) anchor.item.first else anchor.item.last)}")
        val next = "directly $side ${names.shown(region)}"
        val leaving = items
            .filter { it.region == null && it.first in region && if (anchor.isAbove) it.rank <= rank else it.rank > rank }
            .map { it.first }
        return if (leaving.isEmpty()) {
            Place(next)
        } else {
            Place("$next, and move ${names.shown(leaving)} out of ${names.shown(region)}, to the other side of $moved", leaving)
        }
    }

    /** Where a function of the class goes when it leaves the region of an interface. Next to its overloads, when it has some. */
    fun placeOf(function: KtNamedFunction, band: FunctionBand): Place {
        val blocks = ownBlocks.filter { block -> inAnyOrder.any { it.first == block.first } }
        val overload = order.placeOutside(blocks, function)
        return if (overload != null) {
            Place("directly ${if (overload.goesBelow) "below" else "above"} ${names.shown(overload.overload)}")
        } else {
            placeOf(rankOf(band), names.shown(function))
        }
    }

    /** What something with this [rank] goes next to: the last item before it, or else the first one after it. */
    private fun anchorFor(rank: Int, items: List<Item>, moving: Region?): Anchor? {
        fun regionAround(item: Item) = item.region ?: groups.regions.pathTo(item.first).firstOrNull().takeIf { it != moving }
        val neighbors = if (rank.isOfInterface()) items.filter { it.rank.isOfInterface() }.ifEmpty { items } else items
        val before = neighbors.lastOrNull { it.rank <= rank }
            ?: return neighbors.firstOrNull()?.let { Anchor(it, regionAround(it), isAbove = true) }
        val region = regionAround(before)
        // The functions of a region stay together, so when they come later than what moves, the whole region does.
        val isInLaterRegion = region != null && items.any { it.region == region && it.rank > rank }
        return Anchor(before, region, isAbove = isInLaterRegion)
    }

    private fun inPlaceFor(rank: Int): List<Item> = if (rank.isOfInterface()) inHeaderOrder else inAnyOrder

    private fun Int?.isOfInterface() = this != null && this in INTERFACES until INTERNAL_OR_PROTECTED

    private fun top(): String {
        val lastEntry = body.declarations.lastOrNull { it is KtEnumEntry }
        return if (lastEntry == null) "to the top of the class" else "directly below the enum entries"
    }

    /** Properties and `init` blocks never move, so a function above the last one is out of place. */
    private fun inPlaceOf(items: List<Item>): List<Item> {
        val (initialization, rest) = items.sortedBy { it.offset }.partition { it.rank == INITIALIZATION }
        val last = initialization.lastOrNull()
        return initialization + inOrder(rest.filter { last == null || it.offset > last.offset }) { it.rank }
    }

    private fun fits(rank: Int, offset: Int, items: List<Item>): Boolean =
        items.none { if (it.offset < offset) it.rank > rank else it.rank < rank }

    private fun itemOf(home: Home, rank: Int): Item {
        val content = groups.contentOf(home.region)
        return Item(rank, offsetOf(home.region), content.first(), content.last(), home.region)
    }

    private fun offsetOf(region: Region): Int = groups.functions.first { it in region }.offset

    private fun rankOf(declaration: KtDeclaration): Int? = when (declaration) {
        is KtProperty, is KtClassInitializer -> INITIALIZATION
        is KtSecondaryConstructor -> CONSTRUCTORS
        is KtNamedFunction, is KtEnumEntry, is KtTypeAlias -> null
        is KtObjectDeclaration -> if (declaration.isCompanion()) COMPANION else NESTED_TYPES
        else -> NESTED_TYPES
    }

    /** A member with its place in the order of [ClassMemberOrder]. [region] is set when it is all functions of that region. */
    private class Item(
        val rank: Int,
        val offset: Int,
        val first: KtDeclaration,
        val last: KtDeclaration = first,
        val region: Region? = null,
    )

    /** The [item] to go next to, or the whole [region] around it. */
    private class Anchor(
        val item: Item,
        val region: Region?,
        val isAbove: Boolean,
    )

    private companion object {
        const val INITIALIZATION = 0
        const val CONSTRUCTORS = 1
        const val PUBLIC = 2

        /** Plus the position of the interface in the header. */
        const val INTERFACES = 1_000
        const val INTERNAL_OR_PROTECTED = 10_000
        const val PRIVATE = 10_001
        const val NESTED_TYPES = 10_002
        const val COMPANION = 10_003
    }
}

private val KtDeclaration.offset: Int get() = startOffsetSkippingComments
