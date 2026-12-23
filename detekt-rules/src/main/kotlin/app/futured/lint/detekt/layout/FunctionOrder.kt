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

/** What the order counts once: one function, or all functions of an outermost [region], at the position of the first one. */
internal class FunctionBlock(
    val band: FunctionBand,
    val region: Region?,
    val functions: List<KtNamedFunction>,
) {
    val first: KtNamedFunction get() = functions.first()

    /** Null for a region, also when it holds one function. */
    val singleFunction: KtNamedFunction? get() = first.takeIf { region == null }
}

/** [function] breaks the rules inside [region], measured against [anchor], the first function there that is not private. */
internal class RegionContentProblem(
    val kind: Kind,
    val region: Region,
    val function: KtNamedFunction,
    val anchor: KtNamedFunction,
) {
    enum class Kind { STARTS_WITH_HELPER, OTHER_BAND }
}

/** [function] has the same receiver and name as [overload] and the same band, but another function stands between them. */
internal class SeparatedOverload(
    val function: KtNamedFunction,
    val overload: KtNamedFunction,
)

/**
 * The function order that classes and files share.
 *
 * - A region counts as one [FunctionBlock] with the band of its first function that is not private, so a helper can stay
 *   next to its operation. Its other functions that are not private must have the same band. A private-only region stays private.
 * - Overloads stay together. A less visible overload directly next to its more visible one belongs to it and gets no block of its own.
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

    /** The blocks to put in order. */
    val blocks: List<FunctionBlock>

    /** What is wrong inside the regions, in source order. */
    val regionProblems: List<RegionContentProblem>

    init {
        val byRegion = functions.groupBy { regions.pathTo(it).firstOrNull() }
        val regionBlocks = byRegion.mapNotNull { (region, inside) -> region?.let { blockOf(it, inside) } }
        val single = byRegion[null].orEmpty()
            .filterNot { bands[it] == FunctionBand.PRIVATE && regions.isExtentUnknownAt(it) }
            .minus(overloadsNextToMoreVisibleOnes(functions, regions))
            .mapNotNull { function -> bands[function]?.let { FunctionBlock(it, region = null, listOf(function)) } }
        blocks = (regionBlocks + single).sortedBy { functions.indexOf(it.first) }
        regionProblems = regionBlocks.flatMap { problemsIn(it) }
    }

    /**
     * The overloads in [blocks] that another block of their band separates, or another operation of their region.
     * For a run of overloads only its first function is here, because the rest moves with it.
     * Pass the blocks that are in their place, so that one problem gives one finding.
     */
    fun separatedOverloads(blocks: Collection<FunctionBlock>): List<SeparatedOverload> {
        val between = blocks.groupBy { it.band }.values.flatMap { sameBand -> separated(sameBand.map { it.singleFunction }) }
        val inside = blocks.filter { it.region != null }.flatMap { block -> separated(block.functions.filter { bands[it] == block.band }) }
        return between + inside
    }

    private fun blockOf(region: Region, inside: List<KtNamedFunction>): FunctionBlock? {
        val operations = inside.filter { bands[it] != FunctionBand.PRIVATE }
        val band = if (operations.isEmpty()) FunctionBand.PRIVATE else operations.firstNotNullOfOrNull { bands[it] }
        return band?.let { FunctionBlock(it, region, inside) }
    }

    private fun problemsIn(block: FunctionBlock): List<RegionContentProblem> {
        val region = checkNotNull(block.region)
        val anchor = block.functions.find { bands[it] == block.band } ?: return emptyList()
        if (block.band == FunctionBand.PRIVATE) return emptyList()

        val lateStart = block.first.takeIf { bands[it] == FunctionBand.PRIVATE }
            ?.let { RegionContentProblem(RegionContentProblem.Kind.STARTS_WITH_HELPER, region, it, anchor) }
        val otherBands = block.functions
            .filter { bands[it] !in setOf(null, FunctionBand.PRIVATE, block.band) }
            .map { RegionContentProblem(RegionContentProblem.Kind.OTHER_BAND, region, it, anchor) }
        return listOfNotNull(lateStart) + otherBands
    }

    private fun overloadsNextToMoreVisibleOnes(functions: List<KtNamedFunction>, regions: Regions): Set<KtNamedFunction> {
        val runs = mutableListOf<MutableList<KtNamedFunction>>()
        for (function in functions.filter { regions.pathTo(it).isEmpty() }) {
            val run = runs.lastOrNull()?.takeIf { it.last().callableName == function.callableName }
            if (run == null) runs += mutableListOf(function) else run += function
        }
        return runs.flatMapTo(mutableSetOf()) { run ->
            // An override without a known band is most likely public.
            val mostVisible = run.minOf { bands[it] ?: FunctionBand.PUBLIC }
            run.filter { (bands[it] ?: FunctionBand.PUBLIC) > mostVisible }
        }
    }

    /** Null stands for a region, which separates overloads but is none itself. */
    private fun separated(functions: List<KtNamedFunction?>): List<SeparatedOverload> {
        val lastOverloads = mutableMapOf<String, KtNamedFunction>()
        var previous: KtNamedFunction? = null
        return functions.mapNotNull { function ->
            val before = previous
            previous = function
            function?.let { lastOverloads.put(it.callableName, it) }
                ?.takeIf { it != before }
                ?.let { SeparatedOverload(function, it) }
        }
    }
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
