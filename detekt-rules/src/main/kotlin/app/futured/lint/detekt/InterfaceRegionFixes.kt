package app.futured.lint.detekt

import app.futured.lint.detekt.layout.DirectInterface
import app.futured.lint.detekt.layout.Region
import app.futured.lint.detekt.layout.inOrder
import org.jetbrains.kotlin.psi.KtClassBody
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction

/** Writes how to fix a problem of one class: what moves, where it goes, and which regions that empties. */
internal class InterfaceRegionFixes(
    private val body: KtClassBody,
    private val groups: InterfaceGroups,
    private val names: InterfaceRegionNames,
    private val places: InterfaceRegionPlaces,
) {
    /** The smallest fix: the functions already stand together in their place. Private helpers between them may stay there. */
    fun markersAround(contract: DirectInterface, regionName: String, overrides: List<KtNamedFunction>): String? {
        val (first, last) = overrides.first() to overrides.last()
        val run = body.declarations.dropWhile { it != first }.let { it.take(it.indexOf(last) + 1) }.filterIsInstance<KtNamedFunction>()
        val isTogether = run.first() == first && run.zipWithNext().all { (a, b) -> groups.regions.areAdjacent(a, b) } &&
            run.all { groups.regions.pathTo(it).isEmpty() && (it in overrides || it.isPrivate()) }
        val isSorted = groups.sorted(overrides.map { Operation(it, emptyList()) }, contract).map { it.function } == overrides
        if (!isTogether || !isSorted || !places.fits(run, places.rankOf(contract))) return null
        return "put `// region $regionName` above ${names.shown(first)} and `// endregion` below " +
            if (first == last) "it" else names.shown(last)
    }

    fun newRegion(contract: DirectInterface, regionName: String, overrides: List<KtNamedFunction>): String {
        val moving = groups.sorted(groups.withHelpers(overrides), contract).flatMap { it.functions }
        val place = places.placeOf(places.rankOf(contract), "the new region")
        return "move ${names.shown(moving)} into a new `// region $regionName`, $place${deletion(moving + place.leaving)}"
    }

    fun placeIn(home: Home, function: KtNamedFunction): String {
        val region = names.shown(home.region)
        val inside = groups.contentOf(home.region)
        if (inside.all { it.isPrivate() }) return "into $region, directly above ${names.shown(inside.first())}"

        val neighbor = neighborOf(function, home, inThisOrder(groups.operationsIn(home.region), home))
        return when {
            neighbor == null || (neighbor.isAbove && neighbor.function == inside.last()) -> "to the end of $region"
            else -> "into $region, ${neighbor.shown()}"
        }
    }

    /** The largest part of [operations] that is in the order of the interface, without those that have no place in it. */
    fun inThisOrder(operations: List<Operation>, home: Home): List<Operation> =
        inOrder(
            operations.filter {
                groups.rankOf(it.function, home.contract) != null
            },
        ) { checkNotNull(groups.rankOf(it.function, home.contract)) }

    /** Where an override goes in the order of the interface, next to the ones that are in that order already. */
    fun placeNextTo(function: KtNamedFunction, home: Home, sorted: List<Operation>): String =
        neighborOf(function, home, sorted)?.shown().orEmpty()

    /** Overrides give a region of private helpers another place in the class. */
    fun moveIfNeeded(home: Home): String {
        val rank = places.rankOf(home.contract)
        if (home.holdsOverrides || places.fits(home.region, rank)) return ""
        return movedTo(rank, home.region, "that region")
    }

    /** With another name the region belongs to another section of the class. */
    fun relocation(region: Region, rank: Int): String =
        if (places.fits(region, rank)) "" else movedTo(rank, region, "the region")

    fun merge(region: Region, home: Home): String {
        val inside = groups.functions.filter { it in region }
        val operations = groups.withHelpers(inside.filterNot { it.isPrivate() })
        val leading = inside - operations.flatMap { it.functions }.toSet()
        val sorted = groups.sorted(operations, home.contract)
        val ranks = (groups.operationsIn(home.region) + sorted).mapNotNull { groups.rankOf(it.function, home.contract) }
        val target = names.shown(home.region)
        val to = if (ranks == ranks.sorted()) "to the end of $target" else "into $target, in the order of the interface"
        val moving = leading + sorted.flatMap { it.functions }
        return "move ${names.shown(moving)} $to${deletion(moving)}${moveIfNeeded(home)}"
    }

    /** Without its markers, a group joins the functions around it, which can break the order of the interface. */
    fun orderWithout(group: Region): String {
        val inside = groups.operationsIn(group)
        val outer = groups.regions.pathTo((inside.firstOrNull() ?: return "").function).let { it[it.lastIndex - 1] }
        val around = groups.operationsIn(outer)
        val contract = groups.ownerOf(inside.first().function) ?: return ""
        val joined = (inside + around).sortedBy { it.function.textRange.startOffset }
        val isBroken = listOf(inside, around).all { groups.sorted(it, contract) == it } && groups.sorted(joined, contract) != joined
        return if (isBroken) ", and put the functions of ${names.shown(outer)} in the order of the interface" else ""
    }

    /** The properties and types in a region stay when it moves. */
    fun without(region: Region): String =
        body.othersIn(region).let { if (it.isEmpty()) "" else " without ${names.shown(it)}" }

    fun deletion(moving: List<KtDeclaration>, keeping: Region? = null): String {
        val emptied = groups.regions.emptiedBy(moving, moving = keeping)
        if (emptied.isEmpty()) return ""
        return ", and delete ${names.listed(emptied.map { names.shown(it) })}, which ${if (emptied.size == 1) "is" else "are"} then empty"
    }

    private fun neighborOf(function: KtNamedFunction, home: Home, sorted: List<Operation>): Neighbor? {
        val rank = groups.rankOf(function, home.contract) ?: return null
        val (before, after) = sorted.partition { checkNotNull(groups.rankOf(it.function, home.contract)) < rank }
        return before.lastOrNull()?.let { Neighbor(it.functions.last(), isAbove = true) }
            ?: after.firstOrNull()?.let { Neighbor(it.function, isAbove = false) }
    }

    private fun movedTo(rank: Int, region: Region, shown: String): String {
        val place = places.placeOf(rank, "it", region)
        return ", and move $shown${without(region)} $place${deletion(place.leaving)}"
    }

    /** The function next to which another one stands in the order of the interface. */
    private inner class Neighbor(
        val function: KtNamedFunction,
        val isAbove: Boolean,
    ) {
        fun shown() = "directly ${if (isAbove) "below" else "above"} ${names.shown(function)}"
    }
}
