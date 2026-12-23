package app.futured.lint.detekt

import app.futured.lint.detekt.layout.DirectInterface
import app.futured.lint.detekt.layout.Region
import app.futured.lint.detekt.layout.analyzed
import org.jetbrains.kotlin.analysis.api.symbols.KaClassSymbol
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.psiUtil.containingClassOrObject

/**
 * What moves as one in the region of an interface: an override with its private helpers, or a whole feature group, the [region].
 * It stands at the place of [key], its first override. Null for a group of private helpers.
 */
internal class Block(
    val key: KtNamedFunction?,
    val functions: List<KtNamedFunction>,
    val region: Region? = null,
)

/** The final [sequence] of the blocks in one region. Those in [fixed] stay, and the others go to their place between them. */
internal class BlockSequence(
    val sequence: List<Block>,
    val fixed: Set<Block>,
)

/**
 * The order in which interfaces declare their functions.
 *
 * It compares two overrides only when the same interface declares both, and detekt can read its source.
 * So a function of a parent has no order against one that only the child declares.
 * When the interfaces disagree about two functions, they have no order either.
 */
internal class InterfaceOrder(
    private val groups: InterfaceGroups,
) {
    private val declarations = mutableMapOf<KtNamedFunction, Declarations>()

    /** Puts [staying] and [incoming] blocks into one order, with as few moves as possible. Blocks without an order stay. */
    fun arrange(staying: List<Block>, incoming: List<Block> = emptyList()): BlockSequence {
        val blocks = staying + incoming
        val isBefore = relationOf(blocks)
        val fixed = staying.toMutableList()
        while (true) {
            fun conflicts(block: Block) = fixed.indexOf(block).let { index ->
                fixed.take(index).count { isBefore(block, it) } + fixed.drop(index + 1).count { isBefore(it, block) }
            }
            // Of two that are in the wrong order the later one moves.
            val worst = fixed.filter { conflicts(it) > 0 }
                .maxWithOrNull(compareBy({ conflicts(it) }, { block -> blocks.count { isBefore(it, block) } })) ?: break
            fixed -= worst
        }

        val sequence = fixed.toMutableList()
        val moving = (blocks - fixed.toSet()).toMutableList()
        while (moving.isNotEmpty()) {
            val next = moving.first { block -> moving.none { isBefore(it, block) } }
            moving -= next
            val last = sequence.indexOfLast { isBefore(it, next) }
            val following = sequence.indexOfFirst { isBefore(next, it) }
            sequence.add(
                if (last >= 0) {
                    last + 1
                } else if (following >= 0) {
                    following
                } else {
                    sequence.size
                },
                next,
            )
        }
        return BlockSequence(sequence, fixed.toSet())
    }

    /** Whether one block has to stand before another, directly or because of a block between them. */
    private fun relationOf(blocks: List<Block>): (Block, Block) -> Boolean {
        val indices = blocks.withIndex().associate { it.value to it.index }
        val declared = Array(blocks.size) { a -> BooleanArray(blocks.size) { b -> isDeclaredBefore(blocks[a].key, blocks[b].key) } }
        val all = closureOf(declared)
        // Interfaces that disagree in a circle give no order at all.
        val isInCircle = blocks.indices.map { all[it][it] }
        val before = if (isInCircle.none { it }) {
            all
        } else {
            closureOf(Array(blocks.size) { a -> BooleanArray(blocks.size) { b -> declared[a][b] && !isInCircle[a] && !isInCircle[b] } })
        }
        return { a, b -> before[indices.getValue(a)][indices.getValue(b)] }
    }

    private fun closureOf(relation: Array<BooleanArray>): Array<BooleanArray> {
        val closure = Array(relation.size) { relation[it].copyOf() }
        for (via in closure.indices) {
            closure.filter { it[via] }.forEach { row -> closure[via].forEachIndexed { index, isBefore -> if (isBefore) row[index] = true } }
        }
        return closure
    }

    private fun isDeclaredBefore(a: KtNamedFunction?, b: KtNamedFunction?): Boolean {
        val contract = a?.let { groups.ownerOf(it) }?.takeIf { b != null && groups.ownerOf(b) == it }
        if (a == null || b == null || contract == null) return false
        val (first, second) = declarationsOf(a, contract) to declarationsOf(b, contract)
        val common = first.offsets.keys.intersect(second.offsets.keys)
        val deciding = common.filter { it == first.contract }.ifEmpty { common }
        return deciding.isNotEmpty() && deciding.all { first.offsets.getValue(it) < second.offsets.getValue(it) }
    }

    private fun declarationsOf(function: KtNamedFunction, contract: DirectInterface): Declarations = declarations.getOrPut(function) {
        analyzed(function) {
            val type = contract.entry.typeReference?.type?.fullyExpandedType
            val symbol = type?.expandedSymbol
            val declared = function.symbol.allOverriddenSymbols.filter { overridden ->
                val declaring = overridden.containingDeclaration as? KaClassSymbol
                symbol != null && declaring != null && (declaring == symbol || symbol.isSubClassOf(declaring))
            }
            val sources = declared.mapNotNull { it.psi as? KtNamedFunction }.filter { !it.containingKtFile.isCompiled }
            Declarations(
                symbol?.psi as? KtClassOrObject,
                sources.mapNotNull { source -> source.containingClassOrObject?.let { it to source.textRange.startOffset } }.toMap(),
            )
        }
    }

    /** Where the [contract] itself and its parents declare one function. */
    private class Declarations(
        val contract: KtClassOrObject?,
        val offsets: Map<KtClassOrObject, Int>,
    )
}
