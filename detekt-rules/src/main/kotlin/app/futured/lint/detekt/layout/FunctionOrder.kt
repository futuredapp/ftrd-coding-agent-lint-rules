package app.futured.lint.detekt.layout

import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtModifierListOwner
import org.jetbrains.kotlin.psi.KtNamedFunction

/** The groups of functions, in their order. A file has no protected functions, so there the second one is internal only. */
internal enum class FunctionBand {
    PUBLIC,
    INTERNAL_OR_PROTECTED,
    PRIVATE,
    ;

    companion object {
        /** By the written modifiers. An override without one needs types, see [ClassContracts.bandOf]. */
        fun of(declaration: KtModifierListOwner): FunctionBand = when {
            declaration.hasModifier(KtTokens.PRIVATE_KEYWORD) -> PRIVATE
            declaration.hasModifier(KtTokens.INTERNAL_KEYWORD) -> INTERNAL_OR_PROTECTED
            declaration.hasModifier(KtTokens.PROTECTED_KEYWORD) -> INTERNAL_OR_PROTECTED
            else -> PUBLIC
        }
    }
}

/**
 * What the order counts once, at the position of its first function: all functions of an outermost [region],
 * or one function with the less visible overloads next to it. [main] is the function that gives the block its [band].
 */
internal class FunctionBlock(
    val band: FunctionBand,
    val region: Region?,
    val functions: List<KtNamedFunction>,
    val main: KtNamedFunction = functions.first(),
) {
    val first: KtNamedFunction get() = functions.first()
}

/** The [functions] break the rules inside [region], measured against [anchor], the first function there that they don't fit. */
internal class RegionContentProblem(
    val kind: Kind,
    val region: Region,
    val functions: List<KtNamedFunction>,
    val anchor: KtNamedFunction,
) {
    val function: KtNamedFunction get() = functions.first()

    enum class Kind { STARTS_WITH_HELPER, OTHER_BAND }
}

/**
 * [function] has the same receiver and name as [overload] and the same band, but another function of that band stands between them.
 * To join them, [moving] goes directly next to [overload]: [function], the overloads that follow it, and the helpers that belong to them.
 */
internal class SeparatedOverload(
    val function: KtNamedFunction,
    val moving: List<KtNamedFunction>,
    val overload: KtNamedFunction,
    val goesBelow: Boolean,
)

/**
 * The function order that classes and files share.
 *
 * - A region counts as one [FunctionBlock] with the band of its most visible function, so a helper can stay
 *   next to its operation. What stands in it follows [contentProblems]. A private-only region stays private.
 * - Overloads stay together, see [overloadKey]. The boundary of a region alone does not separate them.
 * - A less visible overload directly next to its more visible one belongs to its block.
 *
 * [functions] are the direct functions of one scope in source order.
 * [bandOf] returns null for a function that this order must not judge, such as an override with an unknown owner.
 * A region with only such functions and helpers gets no block, because nobody knows what the helpers belong to.
 * The same goes for a helper that a missing marker may have left outside its region.
 */
internal class FunctionOrder(
    functions: List<KtNamedFunction>,
    regions: Regions,
    bandOf: (KtNamedFunction) -> FunctionBand?,
) {
    private val bands: Map<KtNamedFunction, FunctionBand?> = functions.associateWith(bandOf)

    /** Only for a name that comes more than once, because a key may need the types. */
    private val overloadKeys: Map<KtNamedFunction, String> =
        functions.groupBy { it.name }.values.filter { it.size > 1 }.flatten().associateWith { it.overloadKey }

    /** The blocks to put in order. */
    val blocks: List<FunctionBlock>

    /** What is wrong inside the regions, in source order. */
    val regionProblems: List<RegionContentProblem>

    init {
        val byRegion = functions.groupBy { regions.pathTo(it).firstOrNull() }
        val regionBlocks = byRegion.mapNotNull { (region, inside) -> region?.let { blockOf(it, inside) } }
        val single = blocksOutsideRegions(byRegion[null].orEmpty(), regions)
            .filterNot { it.band == FunctionBand.PRIVATE && regions.isExtentUnknownAt(it.main) }
        blocks = (regionBlocks + single).sortedBy { functions.indexOf(it.first) }
        regionProblems = regionBlocks.flatMap { contentProblems(checkNotNull(it.region), it.functions, bands::get) }
    }

    /**
     * The overloads in [blocks] that another function of their band separates, in one region, across its boundary or outside regions.
     * A private helper of a public region is not among them, because it may stay next to its operation.
     * Overloads that follow each other move together, so they are one problem. One group stays, see [homeOf].
     * Pass the blocks that are in their place, so that one problem gives one finding.
     */
    fun separatedOverloads(blocks: Collection<FunctionBlock>): List<SeparatedOverload> =
        blocks.groupBy { it.band }.values.flatMap { sameBand ->
            runsOfOverloads(sameBand).groupBy { overloadKeys[it.first().function] }.filterKeys { it != null }.values.flatMap { runs ->
                val home = homeOf(runs)
                val homeIndex = runs.indexOf(home)
                (runs - setOf(home)).map { run ->
                    val goesBelow = runs.indexOf(run) > homeIndex
                    SeparatedOverload(run.first().function, run.flatMap { it.withHelpers() }, home.neighbor(goesBelow), goesBelow)
                }
            }
        }

    /** The overload in [blocks] that [block] can join, when [block] itself is out of place. */
    fun overloadIn(blocks: Collection<FunctionBlock>, block: FunctionBlock): KtNamedFunction? = overloadKeys[block.main]
        ?.takeIf { block.region == null }
        ?.let { key -> runsOfOverloads(blocks.filter { it.band == block.band }).filter { overloadKeys[it.first().function] == key } }
        ?.takeIf { it.isNotEmpty() }
        ?.let { homeOf(it).neighbor(goesBelow = true) }

    private fun blockOf(region: Region, inside: List<KtNamedFunction>): FunctionBlock? {
        val operations = inside.filter { bands[it] != FunctionBand.PRIVATE }
        val band = if (operations.isEmpty()) FunctionBand.PRIVATE else operations.mapNotNull { bands[it] }.minOrNull()
        return band?.let { FunctionBlock(it, region, inside) }
    }

    /** One block for each function, and none for a less visible overload next to a more visible one, whose block it joins. */
    private fun blocksOutsideRegions(functions: List<KtNamedFunction>, regions: Regions): List<FunctionBlock> {
        val runs = mutableListOf<MutableList<KtNamedFunction>>()
        for (function in functions) {
            val run = runs.lastOrNull()
                ?.takeIf { overloadKeys[function] != null && overloadKeys[it.last()] == overloadKeys[function] }
                ?.takeIf { regions.areAdjacent(it.last(), function) }
            if (run == null) runs += mutableListOf(function) else run += function
        }
        return runs.flatMap { run ->
            // An override without a known band is most likely public.
            val visibility = run.map { bands[it] ?: FunctionBand.PUBLIC }
            val mains = run.indices.filter { visibility[it] == visibility.min() }
            mains.mapIndexedNotNull { index, main ->
                val from = if (index == 0) 0 else main
                val to = mains.getOrElse(index + 1) { run.size }
                bands[run[main]]?.let { FunctionBlock(it, region = null, run.subList(from, to), run[main]) }
            }
        }
    }

    /** The functions of the band of [blocks], in groups of overloads with no other function of the band between them. */
    private fun runsOfOverloads(blocks: List<FunctionBlock>): List<List<Operation>> {
        val runs = mutableListOf<MutableList<Operation>>()
        for (operation in blocks.flatMap { block -> block.functions.filter { bands[it] == block.band }.map { Operation(it, block) } }) {
            val key = overloadKeys[operation.function]
            val run = runs.lastOrNull()?.takeIf { key != null && overloadKeys[it.last().function] == key }
            if (run == null) runs += mutableListOf(operation) else run += operation
        }
        return runs
    }

    /** The first group of overloads stays, but private helpers need a region, so a group that has them there wins over one outside. */
    private fun homeOf(runs: List<List<Operation>>): List<Operation> =
        runs.first().takeIf { run -> run.any { it.isInRegion } } ?: runs.find { run -> run.any { it.hasHelpers } } ?: runs.first()

    /** The function to go next to, in a region when there is one, for the same reason as in [homeOf]. */
    private fun List<Operation>.neighbor(goesBelow: Boolean): KtNamedFunction {
        val candidates = filter { it.isInRegion }.ifEmpty { this }
        return (if (goesBelow) candidates.last() else candidates.first()).function
    }

    /** One function of the band of its [block]. */
    private inner class Operation(
        val function: KtNamedFunction,
        val block: FunctionBlock,
    ) {
        /** Up to the next operation of its region. */
        private val helpers: List<KtNamedFunction> = if (block.region == null || block.band == FunctionBand.PRIVATE) {
            emptyList()
        } else {
            block.functions.dropWhile { it != function }.drop(1).takeWhile { bands[it] == FunctionBand.PRIVATE }
        }
        val isInRegion = block.region != null
        val hasHelpers = helpers.isNotEmpty()

        fun withHelpers(): List<KtNamedFunction> = listOf(function) + if (isInRegion) helpers else block.functions - function
    }
}

/**
 * What is wrong with the [functions] in [region], and in the regions inside it.
 * The first function is no private helper, unless all are, and those that are not private have the band of the most visible one.
 * A function that a region reports is not reported again for a region around or inside it.
 */
internal fun contentProblems(
    region: Region,
    functions: List<KtNamedFunction>,
    bandOf: (KtNamedFunction) -> FunctionBand?,
): List<RegionContentProblem> {
    if (functions.all { bandOf(it) == FunctionBand.PRIVATE }) return emptyList()
    val band = functions.mapNotNull(bandOf).minOrNull()
    val otherBand = functions.filter { bandOf(it) !in setOf(null, FunctionBand.PRIVATE, band) }
    val staying = functions - otherBand.toSet()
    val first = staying.first { bandOf(it) != FunctionBand.PRIVATE }

    val nested = region.nested.flatMap { inner -> contentProblems(inner, staying.filter { it in inner }, bandOf) }
    val leading = staying.takeWhile { bandOf(it) == FunctionBand.PRIVATE } - nested.flatMap { it.functions }.toSet()
    return listOfNotNull(
        leading.takeIf { it.isNotEmpty() }?.let { RegionContentProblem(RegionContentProblem.Kind.STARTS_WITH_HELPER, region, it, first) },
    ) +
        otherBand.map {
            RegionContentProblem(
                RegionContentProblem.Kind.OTHER_BAND,
                region,
                listOf(it),
                functions.first { function ->
                    bandOf(function) ==
                        band
                },
            )
        } +
        nested
}

/**
 * The largest part of [items] that is already in the order of [rank]. The rest has to move, so this is the smallest number of moves.
 * Of several such parts it keeps the one with the lowest ranks, so with one helper above one public function the helper moves.
 *
 * Adding an item in its right place changes nothing for the others: the choice between two parts depends only on where they differ.
 * That keeps the baseline entries of old findings.
 */
internal fun <T> inOrder(items: List<T>, rank: (T) -> Int): List<T> {
    val ranks = items.map(rank)
    // The best part that starts with each item, as indices, found from the last item to the first.
    val best = arrayOfNulls<List<Int>>(items.size)
    val order = Comparator<List<Int>> { a, b -> compareParts(a, b, ranks) }
    for (index in items.indices.reversed()) {
        val rest = (index + 1..items.lastIndex).filter { ranks[it] >= ranks[index] }.mapNotNull { best[it] }
        best[index] = listOf(index) + rest.minWithOrNull(order).orEmpty()
    }
    return best.filterNotNull().minWithOrNull(order).orEmpty().map { items[it] }
}

/** The better part comes first: the longer one, then the one with lower ranks, then the one that starts to differ earlier. */
private fun compareParts(a: List<Int>, b: List<Int>, ranks: List<Int>): Int = when {
    a.size != b.size -> b.size - a.size
    a.sumOf { ranks[it] } != b.sumOf { ranks[it] } -> a.sumOf { ranks[it] } - b.sumOf { ranks[it] }
    else -> a.zip(b).map { (x, y) -> x - y }.firstOrNull { it != 0 } ?: 0
}
