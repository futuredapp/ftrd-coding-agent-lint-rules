package app.futured.lint.detekt

import app.futured.lint.detekt.layout.Region
import app.futured.lint.detekt.layout.Regions
import org.jetbrains.kotlin.psi.KtDeclaration

/** The declarations and regions of a file as a tree that can change. The source stays as it is. */
internal class FileTree(
    declarations: List<KtDeclaration>,
    regions: Regions,
) {
    private val nodes = mutableMapOf<Any, FileNode>()
    val root = FileNode(declaration = null, region = null)

    init {
        fill(root, declarations, regions.roots)
    }

    val declarations: List<KtDeclaration> get() = root.declarations

    /** The regions that still have a place, with or without content. */
    operator fun contains(region: Region): Boolean = nodeOf(region).let { it.parent != null }

    fun nodeOf(declaration: KtDeclaration): FileNode = nodes.getValue(declaration)

    fun nodeOf(region: Region): FileNode = nodes.getValue(region)

    /** The node in this tree for the same thing as [other], which is from another tree of the file. */
    fun nodeLike(other: FileNode): FileNode = nodes.getValue(other.declaration ?: checkNotNull(other.region))

    /** Takes [region] out, and leaves all of it but the [moving] declarations behind. A region inside stays when all of it does. */
    fun split(region: Region, moving: Set<KtDeclaration>): FileNode {
        val node = nodeOf(region)
        val staying = node.takeOut(node.source - moving)
        val place = checkNotNull(node.parent)
        place.insert(staying, place.children.indexOf(node))
        node.detach()
        return node
    }

    /** Takes out each region that had declarations and has none now. */
    fun prune(regions: List<Region>) {
        for (region in regions) {
            prune(region.nested)
            val node = nodeOf(region)
            if (node.source.isNotEmpty() && node.declarations.isEmpty()) node.detach()
        }
    }

    private fun fill(parent: FileNode, declarations: List<KtDeclaration>, regions: List<Region>) {
        val inside = regions.associateWith { region -> declarations.filter { it in region } }
        val single = declarations - inside.values.flatten().toSet()
        val byOffset = single.map { it.textRange.endOffset to FileNode(it, region = null) } +
            regions.map { it.start.textRange.startOffset to FileNode(declaration = null, it) }
        parent.insert(byOffset.sortedBy { it.first }.map { it.second }, 0)
        parent.children.forEach { node ->
            nodes[node.declaration ?: checkNotNull(node.region)] = node
            node.region?.let { fill(node, inside.getValue(it), it.nested) }
        }
        parent.source = declarations
    }
}

/** One declaration, one region, or the file itself, which has neither. */
internal class FileNode(
    val declaration: KtDeclaration?,
    val region: Region?,
) {
    var parent: FileNode? = null
        private set
    val children = mutableListOf<FileNode>()

    /** What it holds in the source. */
    var source: List<KtDeclaration> = listOfNotNull(declaration)

    val declarations: List<KtDeclaration> get() = listOfNotNull(declaration) + children.flatMap { it.declarations }

    /** From this node to the one just below the file. */
    val path: List<FileNode> get() = generateSequence(this) { it.parent }.filter { it.parent != null }.toList()

    fun detach() {
        parent?.children?.remove(this)
        parent = null
    }

    fun insert(nodes: List<FileNode>, index: Int) {
        nodes.forEach { it.detach() }
        nodes.forEach { it.parent = this }
        children.addAll(index, nodes)
    }

    /** Puts [nodes] directly next to this node. */
    fun insertBeside(nodes: List<FileNode>, isBelow: Boolean) {
        nodes.forEach { it.detach() }
        val place = checkNotNull(parent)
        place.insert(nodes, place.children.indexOf(this) + if (isBelow) 1 else 0)
    }

    /** Detaches the largest parts that hold only [declarations] in the source, so the order of the fixes makes no difference. */
    fun takeOut(declarations: List<KtDeclaration>): List<FileNode> = children.toList().flatMap { child ->
        if (child.source.isNotEmpty() && declarations.containsAll(child.source)) {
            listOf(child.also { it.detach() })
        } else {
            child.takeOut(declarations)
        }
    }
}
