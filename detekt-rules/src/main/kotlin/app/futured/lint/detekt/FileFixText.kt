package app.futured.lint.detekt

import app.futured.lint.detekt.layout.Region
import app.futured.lint.detekt.layout.Regions
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction

/**
 * Writes a fix as steps on the way to [target].
 *
 * A step names a declaration or region that stays, and everything that has to stand between that and what moves.
 * So nobody has to know which of the other fixes are already done.
 */
internal class FileFixText(
    private val names: FileNames,
    private val declarations: List<KtDeclaration>,
    private val regions: Regions,
    private val target: FileTarget,
    /** The declarations that some finding tells to move. What else moves goes along with them. */
    private val reported: Set<KtDeclaration>,
) {
    /** How to bring [moving] to their places. The [region] moves as one, unless other fixes empty it. [leaving] is one they come from. */
    fun fixOf(moving: List<KtDeclaration>, region: Region? = null, leaving: Region? = null): String {
        val own = if (region != null && region in target.tree) listOf(target.tree.nodeOf(region)) else moving.map { target.tree.nodeOf(it) }
        val steps = stepsOf(own.filter { target.placementOf(it) != null }.toSet())
        val from = leaving?.takeIf { steps.size == 1 && steps.single().isOwn }?.let { " out of ${names.shown(it)}," }.orEmpty()
        return "move " + steps.joinToString(", and ") { shown(it, from) } + deletion(steps.flatMap { it.nodes })
    }

    private fun stepsOf(own: Set<FileNode>): List<Step> {
        val open = own.toMutableSet()
        return own.mapNotNull { node -> if (node in open) stepWith(node, own).also { open -= it.nodes.toSet() } else null }
    }

    private fun stepWith(node: FileNode, own: Set<FileNode>): Step {
        val siblings = checkNotNull(node.parent).children
        val index = siblings.indexOf(node)
        val run = siblings.take(index).takeLastWhile { !isAnchor(it) } + siblings.drop(index).takeWhile { !isAnchor(it) }
        fun step(anchor: FileNode?, isBelow: Boolean) =
            anchor?.let { stepNextTo(it, run, own, passedBy(node, it, run), isBelow) }
        val above = step(siblings.getOrNull(siblings.indexOf(run.first()) - 1), isBelow = true)
        val below = step(siblings.getOrNull(siblings.indexOf(run.last()) + 1), isBelow = false)
        val sides = if (target.placementOf(node)?.isBelow == true) listOf(above, below) else listOf(below, above)
        return sides.filterNotNull().minWith(
            compareBy({ step -> step.nodes.count { target.placementOf(it) == null } }, { countInTheWay(it, node, above, below) }),
        )
    }

    /**
     * The functions that the region [node] leaves behind on its way to the [anchor], although they belong on its other side.
     * They would be members of their own then, and in the majority they would send the region back. So they come along.
     */
    private fun passedBy(node: FileNode, anchor: FileNode, run: List<FileNode>): List<FileNode> {
        val leftBehind = target.leftBehind[node.region].orEmpty().filterIsInstance<KtNamedFunction>()
        if (leftBehind.isEmpty()) return emptyList()
        val isDown = declarations.indexOf(node.declarations.first()) < declarations.indexOf(anchor.source.firstOrNull())
        val wrongSide = if (isDown) run.dropWhile { it != node } else run.takeWhile { it != node }
        return wrongSide.filter { it.declaration in leftBehind }
    }

    /** What would still stand between [node] and its right place after this [step] alone, because it needs a fix of its own. */
    private fun countInTheWay(step: Step, node: FileNode, above: Step?, below: Step?): Int {
        val section = target.sectionOf(node) ?: return 0
        val from = above?.anchor?.source?.lastOrNull()?.let { declarations.indexOf(it) + 1 } ?: 0
        val to = below?.anchor?.source?.firstOrNull()?.let { declarations.indexOf(it) } ?: declarations.size
        val between = if (from < to) declarations.subList(from, to) else emptyList()
        return (between - step.nodes.flatMap { it.declarations }.toSet()).mapNotNull { target.sectionOf(target.tree.nodeOf(it)) }
            .count { if (step == above) it < section else it > section }
    }

    private fun isAnchor(node: FileNode): Boolean = target.placementOf(node) == null && !target.isLeftBehind(node)

    /** From the far end of [run] to the [anchor]: what has to stand between them comes along. */
    private fun stepNextTo(anchor: FileNode, run: List<FileNode>, own: Set<FileNode>, passed: List<FileNode>, isBelow: Boolean): Step {
        val chosen = own + passed
        val nodes = mutableListOf<FileNode>()
        for (next in if (isBelow) run.asReversed() else run) {
            if (next in chosen || isUnreported(next) || nodes.any { mustStandBetween(next, it) }) nodes += next
        }
        return Step(
            nodes = if (isBelow) nodes.asReversed() else nodes,
            isOwn = own.containsAll(nodes),
            isDirect = nodes.any { it in own && target.placementOf(it)?.isDirect == true },
            side = if (isBelow) "below" else "above",
            anchor = anchor,
        )
    }

    private fun isUnreported(node: FileNode): Boolean = target.placementOf(node) != null && node.declarations.none { it in reported }

    /** Whether [node], which is nearer to the anchor, may not end up behind [other]. */
    private fun mustStandBetween(node: FileNode, other: FileNode): Boolean =
        node.parent?.region != null || target.sectionOf(node) != target.sectionOf(other) || hasOverloads(node) || hasOverloads(other)

    private fun hasOverloads(node: FileNode): Boolean = node.declarations.any { it is KtNamedFunction && names.hasOverloads(it) }

    private fun shown(step: Step, from: String): String {
        val isList = step.nodes.size > 1
        val moving = names.listed(step.nodes.map { shown(it, isList, step.nodes.mapNotNull { other -> other.declaration }) })
        val order = if (step.isOwn) "" else " in this order"
        return "$moving$from ${if (step.isDirect) "directly " else ""}${step.side} ${names.shown(step.anchor)}$order"
    }

    /** A region moves without the declarations that have a place of their own, also when that is in the same list. */
    private fun shown(node: FileNode, isInList: Boolean, listed: List<KtDeclaration>): String {
        val region = node.region ?: return names.shown(node)
        val staying = declarations.filter { it in target.leftBehind[region].orEmpty() || (it in listed && it in region) }
        return when {
            staying.isEmpty() -> names.shown(region)
            isInList -> "${names.shown(region)} (without ${names.shown(staying)})"
            else -> "${names.shown(region)} without ${names.shown(staying)}"
        }
    }

    /**
     * What to do about the regions that hold nothing once [moved] are in their places. Other fixes may have to empty them too.
     * A region inside a moving one gets empty when only a part of it stays behind.
     */
    private fun deletion(moved: List<FileNode>): String {
        val single = moved.mapNotNull { it.declaration }.toSet()
        val behind = moved.flatMap { target.leftBehind[it.region].orEmpty() }.toSet()
        fun leaving(inside: List<KtDeclaration>) = if (behind.containsAll(inside)) single else single + behind

        val emptied = allRegions(regions.roots).filter { it !in target.tree }
            .map { region -> region to declarations.filter { it in region } }.filter { (_, inside) -> inside.any { it in leaving(inside) } }
        val (now, later) = emptied.partition { (_, inside) -> leaving(inside).containsAll(inside) }
        return deletionOf(now.map { it.first }) { ", which $it then empty" } +
            deletionOf(later.map { it.first }) { " when nothing is left in " + if (later.size == 1) "it" else "them" }
    }

    private fun deletionOf(emptied: List<Region>, condition: (verb: String) -> String): String =
        if (emptied.isEmpty()) "" else ", and delete ${listed(emptied)}${condition(if (emptied.size == 1) "is" else "are")}"

    private fun listed(emptied: List<Region>): String = names.listed(emptied.map { names.shown(it) })

    private fun allRegions(level: List<Region>): List<Region> = level.flatMap { listOf(it) + allRegions(it.nested) }

    /** One group that goes to one place: the [nodes] in their order, directly next to the [anchor]. */
    private class Step(
        val nodes: List<FileNode>,
        /** Whether they all belong to the finding. */
        val isOwn: Boolean,
        val isDirect: Boolean,
        val side: String,
        val anchor: FileNode,
    )
}
