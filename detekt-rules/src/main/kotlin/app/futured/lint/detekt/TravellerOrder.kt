package app.futured.lint.detekt

import org.jetbrains.kotlin.psi.KtNamedFunction

/** The order of the [Traveller]s that go to the same place, next to those [staying]. */
internal class TravellerOrder(
    private val arrangement: Arrangement,
    private val staying: List<Member>,
    private val overloads: Overloads,
) {
    /**
     * Overloads stand together, then come the sections in their order, then the order in the code.
     * In a section the functions with overloads are next to the member that stays, so that only their fixes have to name each other.
     * One with an overload beyond that place is next to that overload instead.
     */
    fun orderOf(group: List<Traveller>, isAbove: Boolean): Comparator<Traveller> = compareBy(
        { it.anchor.closeness },
        { it.section },
        { traveller -> rankOf(traveller, group).let { if (isAbove) -it else it } },
        { !it.isDown && !it.isLeaving },
        { traveller -> group.filter { areOverloads(it, traveller) }.minOf { it.offset } },
        { it.offset },
    )

    /** The order in one section matters only for overloads. */
    fun isRelevant(other: Traveller, traveller: Traveller, group: List<Traveller>): Boolean {
        if (other.section != traveller.section || other.anchor.closeness != traveller.anchor.closeness) return true
        val same = group.filter { it.section == traveller.section }
        // With overloads of one function only, any order is right.
        if (same.map { overloads.keysOf(it.declarations) }.distinct().singleOrNull()?.size == 1) return false
        return rankOf(other, group) == NEAR || rankOf(traveller, group) == FAR
    }

    /** How far from the member that stays a [traveller] goes among those of its section. */
    private fun rankOf(traveller: Traveller, group: List<Traveller>): Int {
        val anchor = traveller.anchor
        val beyond = staying.getOrNull(if (anchor.isAbove) anchor.gap - 1 else anchor.gap)?.takeIf { it.section == traveller.section }
        return when {
            beyond != null && beyond.functions.any { overloads.keyOf(it) in overloads.keysOf(traveller.declarations) } -> FAR
            hasOverloads(traveller, group) -> NEAR
            else -> BETWEEN
        }
    }

    /** Whether the section of [traveller] has other overloads of its functions. */
    private fun hasOverloads(traveller: Traveller, group: List<Traveller>): Boolean {
        val functions = group.filter { it.section == traveller.section }.flatMap { it.declarations } +
            arrangement.members.filter { it.section == traveller.section }.flatMap { it.functions }
        val count = functions.distinct().filterIsInstance<KtNamedFunction>().groupingBy { overloads.keyOf(it) }.eachCount()
        return overloads.keysOf(traveller.declarations).any { count.getOrDefault(it, 0) > 1 }
    }

    private fun areOverloads(one: Traveller, other: Traveller): Boolean = one == other ||
        (one.region == null && other.region == null && one.section == other.section && startsWithOverload(one, other))

    private fun startsWithOverload(one: Traveller, other: Traveller) =
        overloads.keyOf(one.first)?.let { it in overloads.keysOf(other.declarations) } == true

    private companion object {
        const val NEAR = 0
        const val BETWEEN = 1
        const val FAR = 2
    }
}
