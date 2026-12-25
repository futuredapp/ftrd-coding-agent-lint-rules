package app.futured.lint.detekt

import app.futured.lint.detekt.layout.DirectInterface
import app.futured.lint.detekt.layout.Region
import org.jetbrains.kotlin.psi.KtClassBody
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction

/**
 * What moves in one class to solve all its problems, before any text says so.
 * Each fix describes a part of this one plan, so the fixes of a report fit together, whatever the order somebody applies them in.
 */
internal class InterfacePlan(
    private val body: KtClassBody,
    private val groups: InterfaceGroups,
) {
    val order = InterfaceOrder(groups)

    /** The interfaces that need a new region. */
    val missing: List<DirectInterface> = if (groups.switches.requireRegions) groups.homeless else emptyList()

    /** Regions with a feature name that can go into the region of their interface as they are. */
    val movingGroups: Map<Region, Home> = groups.strays.filterKeys { region ->
        region.nested.isEmpty() && body.othersIn(region).isEmpty() && !groups.contentOf(region).first().isPrivate() &&
            groups.contracts.interfacesNamed(region.name).isEmpty()
    }

    /** The overrides that go to a region of their interface, by that interface. */
    private val incoming: Map<DirectInterface, List<KtNamedFunction>> =
        groups.homes.mapValues { (contract, home) -> overridesOutside(home, contract) } +
            missing.associateWith { groups.contracts.overridesOf(it) }

    private val inInterfaceRegions: List<KtNamedFunction> =
        (groups.homes.values.map { it.region } + groups.duplicates.keys).flatMap { groups.contentOf(it) }.distinct()

    /** The functions of the class that leave the region of an interface. */
    val foreign: List<KtNamedFunction> = inInterfaceRegions.filter { groups.isOwn(it) && groups.contracts.bandOf(it) != null }

    /** The overrides that leave the region of another interface for a place outside regions, see [InterfaceGroups.isLoose]. */
    val loose: List<KtNamedFunction> = inInterfaceRegions.filter { groups.isLoose(it) }

    /** Groups in a group of an interface region. They lose their markers, as the [InterfaceGroups.repeated] ones do. */
    val deep: Map<Region, Region> = groups.homes.values.flatMap { home ->
        deepIn(home.region, isGroup = false).map { it to home.region }
    }.toMap()

    private val overridesThatMove = incoming.values.flatten().toSet()
    private val helpers = mutableMapOf<KtNamedFunction, List<KtNamedFunction>>()

    /** The private helpers that a region leaves behind when it moves out of another one, and that go into it. */
    val helpersLeftBy = mutableMapOf<Region, List<KtNamedFunction>>()

    /** All functions that leave the region they stand in, but for those that move with the whole region. */
    val leaving: Set<KtNamedFunction> by lazy(LazyThreadSafetyMode.NONE) {
        overridesThatMove + foreign + loose + helpers.values.flatten() + helpersLeftBy.values.flatten()
    }

    /** The final content of each region of an interface, and of the feature groups in it. */
    private val sequences = mutableMapOf<Region, BlockSequence>()

    init {
        (overridesThatMove + loose).forEach { helpers[it] = helpersBelow(it) }
        val homeRegions = groups.homes.values.map { it.region }.toSet()
        allRegions(groups.regions.roots).filter { it !in homeRegions && it !in movingGroups }.forEach { assignHelpersLeftIn(it) }
        groups.homes.values.forEach { arrange(it) }
        movingGroups.keys.forEach { region ->
            sequences[region] =
                order.arrange(groups.contentOf(region).filter { !it.isPrivate() }.map { blockOf(it) })
        }
    }

    fun incomingTo(contract: DirectInterface): List<KtNamedFunction> = incoming[contract].orEmpty()

    fun sequenceOf(region: Region): BlockSequence = sequences.getValue(region)

    /** The content of the new region for a [missing] interface. */
    fun contentFor(contract: DirectInterface): List<KtNamedFunction> =
        order.arrange(emptyList(), incomingTo(contract).map { blockOf(it) }).sequence.flatMap { it.functions }

    /** The parts of an interface region that have an order of their own: the region itself, its feature groups, and groups to come. */
    fun levelsOf(home: Home): List<Region> =
        listOf(home.region) + groupsIn(home) + movingGroups.filterValues { it == home }.keys

    /** An override with the helpers that go with it: those directly below it in a region, and those that would be left alone there. */
    fun blockOf(function: KtNamedFunction): Block =
        Block(function, listOf(function) + (helpers[function] ?: helpersBelow(function)))

    /** The regions that hold nothing once all of [departures] have left. */
    fun emptiedBy(departures: List<Departure>): List<Region> = allRegions(groups.regions.roots).filter { region ->
        val inside = body.declarations.filter { it in region }
        inside.isNotEmpty() && inside.all { declaration -> departures.any { it.declaration == declaration && it.leaves(region) } }
    }

    fun stayingIn(region: Region): List<KtNamedFunction> = groups.contentOf(region).filter { it !in leaving }

    /** Whether [function] leaves [region], although it may stay in one around it. */
    private fun isLeaving(function: KtNamedFunction, region: Region): Boolean =
        function in overridesThatMove || function in foreign || function in loose || helpers.values.any { function in it } ||
            helpersLeftBy.values.any { function in it } ||
            groups.nested.keys.any { inner -> isMovingOut(inner) && inner.start in region && function in inner }

    private fun isMovingOut(region: Region) = region in groups.nested && region !in groups.duplicates

    private fun overridesOutside(home: Home, contract: DirectInterface): List<KtNamedFunction> {
        val content = groups.contentOf(home.region).toSet()
        val inGroups = movingGroups.filterValues { it == home }.keys.flatMap { groups.contentOf(it) }
        // In another region with the name of the interface, an override with an unknown owner goes along.
        val unknown = groups.duplicates.filterValues { it == home }.keys.flatMap { groups.contentOf(it) }
            .filter { !it.isPrivate() && !groups.isOwn(it) && groups.ownerOf(it) == null }
        return (groups.contracts.overridesOf(contract) + unknown)
            .filter { it !in content && it !in inGroups && !groups.isUnclear(it) }
            .sortedBy { it.textRange.startOffset }
    }

    private fun helpersBelow(function: KtNamedFunction): List<KtNamedFunction> {
        val region = groups.regions.pathTo(function).lastOrNull() ?: return emptyList()
        return groups.functions.dropWhile { it != function }.drop(1)
            .takeWhile { it.isPrivate() && groups.regions.pathTo(it).lastOrNull() == region }
    }

    /** Private helpers alone would make a region of private functions, so the last override or region that leaves takes them along. */
    private fun assignHelpersLeftIn(region: Region) {
        val inside = groups.functions.filter { it in region }
        // Those that belong to the region of an interface around this one stay there. It may hold nothing else yet.
        val staying = inside.filterNot { isLeaving(it, region) || groups.homes.values.any { home -> it in groups.contentOf(home.region) } }
        if (staying.isEmpty() || staying.any { !it.isPrivate() }) return
        val last = inside.lastOrNull { it in overridesThatMove }
        val inner = groups.nested.keys.lastOrNull { isMovingOut(it) && it.start in region }
        when {
            last != null -> helpers[last] = helpers.getValue(last) + staying
            inner != null -> helpersLeftBy[inner] = helpersLeftBy[inner].orEmpty() + staying
        }
    }

    private fun arrange(home: Home) {
        val region = home.region
        val staying = stayingIn(region)
        val byGroup = staying.groupBy { groupOf(it, region) }
        val direct = byGroup[null].orEmpty().filterNot { it.isPrivate() }.map { blockOf(it) }
        val inGroups = byGroup.entries.mapNotNull { (group, functions) ->
            if (group == null) return@mapNotNull null
            val content = order.arrange(functions.filterNot { it.isPrivate() }.map { blockOf(it) })
            sequences[group] = content
            Block(content.sequence.firstOrNull()?.key, functions, group)
        }
        val groupsToCome = movingGroups.filterValues { it == home }.keys.map { group ->
            val content = order.arrange(groups.contentOf(group).filterNot { it.isPrivate() }.map { blockOf(it) })
            Block(content.sequence.first().key, groups.contentOf(group), group)
        }
        val toCome = (incomingTo(home.contract).map { blockOf(it) } + groupsToCome).sortedBy { it.functions.first().textRange.startOffset }
        sequences[region] = order.arrange((direct + inGroups).sortedBy { it.functions.first().textRange.startOffset }, toCome)
    }

    private fun groupsIn(home: Home): List<Region> =
        groups.contentOf(home.region).mapNotNull { groupOf(it, home.region) }.distinct().filter { it in sequences }

    /** The feature group of an interface region that holds [function] once the markers that have to go are gone. */
    private fun groupOf(function: KtNamedFunction, region: Region): Region? =
        groups.regions.pathTo(function).dropWhile { it != region }.drop(1).find { it !in deep && it !in groups.repeated }

    /** A second region of an interface that keeps a property or a type is an ordinary group once its functions are gone. */
    private fun staysAsGroup(region: Region) =
        region !in groups.nested || (region in groups.duplicates && body.othersIn(region).isNotEmpty())

    private fun deepIn(region: Region, isGroup: Boolean): List<Region> = region.nested.filter { staysAsGroup(it) }.flatMap { inner ->
        when {
            inner in groups.repeated -> deepIn(inner, isGroup)
            isGroup -> listOf(inner) + deepIn(inner, isGroup = true)
            else -> deepIn(inner, isGroup = true)
        }
    }

    /** Every region after the ones inside it. */
    private fun allRegions(regions: List<Region>): List<Region> = regions.flatMap { allRegions(it.nested) + it }
}

/** That [declaration] leaves every region for which [leaves] is true. */
internal class Departure(
    val declaration: KtDeclaration,
    val leaves: (Region) -> Boolean = { true },
)
