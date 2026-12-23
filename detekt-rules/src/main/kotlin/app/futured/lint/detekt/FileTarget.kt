package app.futured.lint.detekt

import app.futured.lint.detekt.layout.FunctionBand
import app.futured.lint.detekt.layout.FunctionBlock
import app.futured.lint.detekt.layout.FunctionOrder
import app.futured.lint.detekt.layout.OverloadPlace
import app.futured.lint.detekt.layout.Region
import app.futured.lint.detekt.layout.RegionContentProblem
import app.futured.lint.detekt.layout.Regions
import app.futured.lint.detekt.layout.SeparatedOverload
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.psiUtil.startOffsetSkippingComments

/**
 * The one layout that all fixes of a report lead to. Each fix is a part of the way there, so they fit together in any order.
 * What has no [Placement] stays where it is, and gives the others a place to refer to.
 */
internal class FileTarget(
    declarations: List<KtDeclaration>,
    private val regions: Regions,
    private val order: FunctionOrder,
    members: List<FileMember>,
    private val arrangement: FileArrangement,
    /** Production functions in a region of previews. They have to leave it. */
    intruders: List<FileMember>,
    private val checks: FileChecks,
) {
    val tree = FileTree(declarations, regions)

    /** The overloads that other functions separate once everything else is in its place. */
    val separatedOverloads: List<SeparatedOverload>

    /** What a region does not take along when it moves, because it has a place of its own. */
    val leftBehind: Map<Region, List<KtDeclaration>>

    private val placements = mutableMapOf<FileNode, Placement>()
    private val sections: Map<KtDeclaration, FileSection>

    /** Those that have a place in the [tree] now. The order is that of the tree, see [current]. */
    private val placed = arrangement.inPlace.toMutableList()
    private val productionFunctions = (members + intruders).flatMap { it.block?.functions.orEmpty() }.toSet()
    private val blockOfRegion = members.filter { it.region != null }.mapNotNull { it.block }.associateBy { it.region }

    init {
        val leaving = order.regionProblems.filter { it.kind == RegionContentProblem.Kind.OTHER_BAND }.map { it.function }
        val leavingMembers = leaving.map { memberOf(it) } + intruders
        sections = (members + arrangement.helpers + leavingMembers)
            .flatMap { member -> member.declarations.map { it to member.section } }.toMap()

        order.regionProblems.filter { it.kind == RegionContentProblem.Kind.STARTS_WITH_HELPER }.forEach { problem ->
            place(problem.functions.map { tree.nodeOf(it) }, tree.nodeOf(problem.anchor), isBelow = true)
        }
        leavingMembers.flatMap { it.declarations }.forEach { tree.nodeOf(it).detach() }
        val moves = arrangement.moves.associateBy { it.member }
        val units = moves.keys.filter { it.region == null }.associateWith { member -> member.declarations.map { tree.nodeOf(it) } }
        units.values.flatten().forEach { it.detach() }
        val regionUnits = moves.keys.filter { it.region != null }
            .associateWith { listOf(tree.split(checkNotNull(it.region), (it.declarations - leaving.toSet()).toSet())) }

        (moves.keys + leavingMembers).sortedWith(compareBy({ it.section }, { it.offset })).forEach { member ->
            val nodes = units[member] ?: regionUnits[member] ?: member.declarations.map { tree.nodeOf(it) }
            val place = member.block?.let { order.placeIn(blocks(), it) }
            if (place == null) {
                insert(member, nodes, isDown = moves[member]?.isDown)
            } else {
                join(member.declarations, place, member.section)
            }
            placed += member
        }

        separatedOverloads = order.separatedOverloads(blocks())
        separatedOverloads.forEach { problem ->
            val section = sections.getValue(problem.function)
            placed += problem.moving.filter { regions.pathTo(it).isNotEmpty() }.map { memberOf(it, section) }
            join(problem.moving, problem.place, section)
        }
        leftBehind = moves.keys.mapNotNull { it.region }.associateWith { tree.nodeOf(it).source - tree.nodeOf(it).declarations.toSet() }
        leftBehind.forEach { (region, declarations) -> keepWhole(region.nested, declarations) }
        tree.prune(regions.roots)
        keepWhatStandsRight(FileTree(declarations, regions))
        regions.roots.forEach { emptyWithoutAnchor(it) }
        tree.prune(regions.roots)
    }

    /** Whether [member] still has to move, and not only because another one stood in the wrong place next to it. */
    fun moves(member: FileMember): Boolean {
        val region = member.region?.takeIf { it in tree }
        return region?.let { tree.nodeOf(it) in placements } ?: moves(member.declarations)
    }

    /** Whether one of [declarations] still has to move. When none has, the move of another one solves their problem too. */
    fun moves(declarations: List<KtDeclaration>): Boolean = declarations.any { tree.nodeOf(it) in placements }

    /** How [node] got its place, or null when it stays. */
    fun placementOf(node: FileNode): Placement? = placements[node]

    /** Whether a fix can say what to move next to [node], because that stays. */
    fun isAnchor(node: FileNode): Boolean = node !in placements && !isLeftBehind(node)

    fun sectionOf(node: FileNode): FileSection? = node.declarations.firstNotNullOfOrNull { sections[it] }

    /** Whether [node] is still in a moving region until somebody moves that. So nothing can refer to it. */
    private fun isLeftBehind(node: FileNode): Boolean = node.source.any { declaration -> leftBehind.values.any { declaration in it } }

    private fun memberOf(function: KtNamedFunction, section: FileSection = checks.sectionOf(FunctionBand.of(function))) =
        FileMember(section, listOf(function), block = FunctionBlock(FunctionBand.of(function), region = null, listOf(function)))

    /** The members in the order of the tree. One that went into the region of another one is a part of that. */
    private fun current(): List<FileMember> {
        val index = tree.declarations.withIndex().associate { it.value to it.index }
        return placed.filter { member -> member.region != null || member.block == null || !isInFunctionRegion(member.first) }
            .mapNotNull { member -> referenceOf(member, index)?.let { member to it } }.sortedBy { it.second }.map { it.first }
    }

    /** A region inside a moving one stays behind when nothing of it goes along, also when some of it goes elsewhere. */
    private fun keepWhole(nested: List<Region>, leftBehind: List<KtDeclaration>) {
        for (region in nested) {
            keepWhole(region.nested, leftBehind)
            val node = tree.nodeOf(region)
            val loose = node.source.map { tree.nodeOf(it) }.filter { it !in placements && node !in it.path }
                .map { it.path.last() }.distinct()
            if (loose.isNotEmpty() && leftBehind.containsAll(node.source)) {
                loose.first().insertBeside(listOf(node), isBelow = false)
                node.insert(loose, node.children.size)
            }
        }
    }

    /**
     * When a neighbor moves away, a declaration can be in its place without a move. A fix that sends it there would change nothing.
     * Not when others make room for it, because its fix is the one that moves them.
     */
    private fun keepWhatStandsRight(source: FileTree) {
        for (node in placements.keys.toList().filter { it.parent != null }) {
            val before = source.nodeLike(node)
            val siblings = checkNotNull(node.parent).children
            val index = siblings.indexOf(node)
            val run = siblings.take(index).takeLastWhile { it in placements } + siblings.drop(index).takeWhile { it in placements }
            val makesOthersMove = run.any { placements[it]?.isStray == true } || leftBehind[node.region].orEmpty().isNotEmpty()
            val above = siblings.take(index).lastOrNull { it !in placements }?.let { source.nodeLike(it) }
            val below = siblings.drop(index + 1).firstOrNull { it !in placements }?.let { source.nodeLike(it) }
            val places = before.parent?.children.orEmpty()
            val isInside = before.parent?.region == node.parent?.region && listOfNotNull(above, below).all { it.parent == before.parent }
            val stable = listOfNotNull(above, before, below).map { places.indexOf(it) }
            if (!makesOthersMove && isInside && stable == stable.sorted()) placements -= node
        }
    }

    /**
     * When nothing in [region] stays, no fix can say what to move next to there. So those that came go beside it, in the same order.
     * What they stand between is left behind there. The part above the first of them keeps the region, and the rest goes along.
     */
    private fun emptyWithoutAnchor(region: Region) {
        region.nested.forEach { emptyWithoutAnchor(it) }
        tree.prune(region.nested)
        val node = tree.nodeOf(region)
        if (node.parent == null || node.children.any { isAnchor(it) }) return

        val above = node.children.takeWhile { it in placements }
        node.insertBeside(above, isBelow = false)
        node.insertBeside(node.children.dropWhile { it !in placements }, isBelow = true)
    }

    private fun referenceOf(member: FileMember, index: Map<KtDeclaration, Int>): Int? =
        contentOf(member).mapNotNull { index[it] }.minOrNull()

    /** Functions can have gone into the region of the member or out of it. */
    private fun contentOf(member: FileMember): List<KtDeclaration> {
        val inside = member.region?.let { tree.nodeOf(it).declarations } ?: return member.declarations
        return if (member.block == null) inside else inside.filter { it in productionFunctions }
    }

    private fun isInFunctionRegion(declaration: KtDeclaration): Boolean =
        tree.nodeOf(declaration).path.last().region in blockOfRegion.keys

    /** The function blocks as the tree has them now, so that an overload finds the others where they will be. */
    private fun blocks(): List<FunctionBlock> = current().mapNotNull { member ->
        val block = member.block
        if (block == null || member.region == null) return@mapNotNull block

        FunctionBlock(block.band, block.region, contentOf(member).filterIsInstance<KtNamedFunction>(), block.main)
    }

    private fun join(moving: List<KtDeclaration>, place: OverloadPlace, section: FileSection) {
        val joining = (moving - place.leaving.toSet()).map { tree.nodeOf(it) }
        joining.forEach { it.detach() }
        // A less visible overload stays next to its more visible one, so nothing goes between the two.
        val pair = placed.find { it.region == null && place.overload in it.declarations && !isInFunctionRegion(place.overload) }
        val next = place.region?.let { tree.nodeOf(it) } ?: tree.nodeOf(pair?.let { edgeOf(it, place.goesBelow) } ?: place.overload)
        place(joining, next, place.goesBelow, isDirect = true)
        if (place.region != null) {
            makeRoom(memberOf(joining.first().declaration as KtNamedFunction, section), joining, next, place.goesBelow)
        }
        place.leaving.forEach { function ->
            val member = memberOf(function)
            tree.nodeOf(function).detach()
            insert(member, listOf(tree.nodeOf(function)), isDown = null)
            placed += member
        }
    }

    /**
     * Puts the [nodes] of [member] between those that it has to follow and those that have to follow it.
     * [isDown] is null when it goes to the end of its section, and else the side from which it comes.
     */
    private fun insert(member: FileMember, nodes: List<FileNode>, isDown: Boolean?) {
        val others = current()
        val anchor = upperFor(member, others, isDown) ?: others.firstOrNull { member.precedes(it) } ?: others.last()
        val isBelow = !member.precedes(anchor)
        val neighbor = others.getOrNull(others.indexOf(anchor) + if (isBelow) 1 else -1)?.let { tree.nodeOf(edgeOf(it, !isBelow)) }
        val edge = tree.nodeOf(edgeOf(anchor, isBelow))
        val region = edge.path.lastOrNull { it.region != null && it.region !in homeOf(member) }
        when {
            region == null -> place(nodes, edge, isBelow)

            neighbor == null || region !in neighbor.path -> place(nodes, region, isBelow)

            !member.isSingleTypeOrPreview -> {
                val side = sideOf(member, region, isBelow)
                place(nodes, region, side)
                makeRoom(member, nodes, region, side)
            }

            // It can go into the region, next to another one there.
            anchor.block == null -> place(nodes, edge, isBelow)

            else -> place(nodes, neighbor, !isBelow)
        }
    }

    private fun upperFor(member: FileMember, others: List<FileMember>, isDown: Boolean?): FileMember? = when (isDown) {
        null -> others.takeWhile { !member.precedes(it) }.lastOrNull()
        true -> others.lastOrNull { it.precedes(member) }?.let { lastArrivalAfter(it, member, others) }
        false -> null
    }

    /** The regions that [member] does not have to leave. A region that moves takes only its functions along. */
    private fun homeOf(member: FileMember): List<Region> {
        val home = if (member.isSingleTypeOrPreview) regions.pathTo(member.first) else emptyList()
        return if (arrangement.moves.any { it.member.region != null && it.member.region == home.firstOrNull() }) emptyList() else home
    }

    /** Those that came to the same place before [member] stay above it, so equal members keep their order. */
    private fun lastArrivalAfter(last: FileMember, member: FileMember, others: List<FileMember>): FileMember =
        others.drop(others.indexOf(last) + 1).takeWhile { it.section == member.section && it !in arrangement.inPlace }.lastOrNull() ?: last

    private fun edgeOf(member: FileMember, isLower: Boolean): KtDeclaration {
        val content = contentOf(member)
        return if (isLower) tree.declarations.last { it in content } else tree.declarations.first { it in content }
    }

    /** Functions can't go into a [region]. So they go to the side of it where the fewest others, and no functions, have to make room. */
    private fun sideOf(member: FileMember, region: FileNode, preferred: Boolean): Boolean {
        val functions = current().filter { it.block != null && region in tree.nodeOf(contentOf(it).first()).path }
        val sides = listOf(preferred, !preferred).filter { isBelow ->
            functions.none { if (isBelow) member.precedes(it) else it.precedes(member) }
        }
        return sides.minBy { straysIn(region, member, it).size }
    }

    /** What would be on the wrong side of [member] leaves [region] and goes to the other side of it. */
    private fun makeRoom(member: FileMember, nodes: List<FileNode>, region: FileNode, isBelow: Boolean) {
        val strays = straysIn(region, member, isBelow).flatMap { stray -> stray.declarations.map { tree.nodeOf(it) } }
        strays.forEach { it.detach() }
        place(strays, if (isBelow) nodes.last() else nodes.first(), isBelow, isStray = true)
    }

    private fun straysIn(region: FileNode, member: FileMember, isBelow: Boolean): List<FileMember> =
        current().filter { it.block == null && region in tree.nodeOf(it.first).path }
            .filter { if (isBelow) member.precedes(it) else it.precedes(member) }.sortedBy { it.section }

    private fun place(nodes: List<FileNode>, next: FileNode, isBelow: Boolean, isDirect: Boolean = false, isStray: Boolean = false) {
        next.insertBeside(nodes, isBelow)
        nodes.forEach { placements[it] = Placement(isBelow, isDirect, isStray) }
    }
}

/** How a node came to its place in the target. */
internal class Placement(
    /** Whether it is easier to describe from what stands above it. */
    val isBelow: Boolean,
    /** Whether it joins its overload. */
    val isDirect: Boolean,
    /** Whether it only makes room for another one. */
    val isStray: Boolean,
)
