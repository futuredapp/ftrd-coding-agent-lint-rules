package app.futured.lint.detekt

import app.futured.lint.detekt.layout.DeclarationRole
import app.futured.lint.detekt.layout.FileOwner
import app.futured.lint.detekt.layout.FileOwnerFinder
import app.futured.lint.detekt.layout.FunctionBand
import app.futured.lint.detekt.layout.FunctionBlock
import app.futured.lint.detekt.layout.FunctionOrder
import app.futured.lint.detekt.layout.OverloadPlace
import app.futured.lint.detekt.layout.Region
import app.futured.lint.detekt.layout.RegionContentProblem
import app.futured.lint.detekt.layout.Regions
import app.futured.lint.detekt.layout.SeparatedOverload
import app.futured.lint.detekt.layout.UseCaseContracts
import app.futured.lint.detekt.layout.callableName
import app.futured.lint.detekt.layout.hasVisibleCallable
import app.futured.lint.detekt.layout.inOrder
import app.futured.lint.detekt.layout.label
import app.futured.lint.detekt.layout.parseRegions
import com.intellij.psi.PsiElement
import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Location
import dev.detekt.api.Rule
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.psiUtil.startOffsetSkippingComments

/**
 * The declarations of a file stand in this order, and empty sections are skipped:
 *
 * 1. the main declaration, which the file is named after
 * 2. the implementation, when the main declaration is an interface
 * 3. related types, such as arguments, results and states
 * 4. error templates, the types with `@IncludeErrors`
 * 5. public functions and extensions
 * 6. internal functions
 * 7. private functions
 * 8. Compose previews and their providers, whatever their visibility
 *
 * The main declaration is a type or a composable with the name of the file, or the one that the other types clearly belong to,
 * see [FileOwnerFinder]. A file of functions, or of equal types, needs none and may have any descriptive name.
 * When several types are visible and the file has not the name of its main one, the rule reports the name too.
 * With one visible type, ktlint's `standard:filename` does. A platform suffix such as `.android.kt` does not count.
 *
 * A named region, `// region Name` to `// endregion`, works as in [ClassMemberOrder]: it may keep private helpers next to their
 * operations, and counts as one block. It moves no preview ahead of production code, and no supporting type ahead of its owner.
 * A region with types only, or with previews only, moves as a whole. The rule also reports malformed markers at file scope,
 * and overloads that do not stand together. Members of a class belong to [ClassMemberOrder].
 *
 * A top-level property never has to move, because that can change the initialization. A type alias may stand anywhere too.
 *
 * The rule runs without type resolution too, in code that only iOS compiles, and checks everything that needs no types there.
 *
 * Known gaps, where the rule stays silent:
 * - A function with an annotation that does not resolve, because it may be a preview. An explicit import of `@Composable`
 *   or `@Preview` is enough to tell.
 * - A class with a supertype that does not resolve, because it may be a preview provider.
 * - The place of a type against the visible composables of a file, when neither has the name of the file.
 * - The main declaration when the name of the file and the relation of the types point to different ones,
 *   such as `UserMapper` and `User` in `User.kt`. The functions and previews are still checked.
 * - The order inside one section, such as arguments before results, and preview providers against previews.
 * - The place of the main composable inside its own region, because the region is the unit.
 * - A template that the file is named after.
 *
 * detekt's own `MatchingDeclarationName` ignores composables, so do not switch it on next to this rule.
 */
class FileDeclarationOrder(
    config: Config = Config.empty,
) : Rule(config, DESCRIPTION) {

    private val useCases by lazy(LazyThreadSafetyMode.NONE) { UseCaseContracts.from(config) }

    override fun visitKtFile(file: KtFile) {
        if (file.isScript()) return
        val packageName = file.packageFqName
        val path = (if (packageName.isRoot) "" else "$packageName.") + file.name
        val identities = mutableMapOf<String, Int>()
        FileLayout(file, useCases).problems().sortedBy { it.location.textRange.startOffset }.forEach { problem ->
            // Only malformed markers and declarations with one signature can still be equal.
            val number = identities.merge(problem.identity, 1, Int::plus) ?: 1
            val signature = "$path$${problem.identity}" + if (number > 1) " #$number" else ""
            report(Finding(Entity(signature, Location.from(problem.location), problem.element), problem.message))
        }
    }

    companion object {
        const val DESCRIPTION = "The declarations of a file have one order: its main one, related types, functions, previews."
    }
}

/** A finding before it has its signature. [element] is where a `@Suppress` works, [location] what the report points to. */
private class FileProblem(
    val identity: String,
    val location: PsiElement,
    val element: KtElement,
    val message: String,
)

private enum class FileSection { MAIN, IMPLEMENTATION, RELATED_TYPES, ERROR_TEMPLATES, PUBLIC, INTERNAL, PRIVATE, PREVIEWS }

/** One thing that has a place in the order: one type or preview, a [block] of functions, or a [region] that holds one section only. */
private class FileMember(
    val section: FileSection,
    val declarations: List<KtDeclaration>,
    val region: Region?,
    val block: FunctionBlock? = null,
    /** Helpers at the start of the [region]. They have to move, so nothing is out of place because of them. */
    leadingHelpers: Set<KtNamedFunction> = emptySet(),
) {
    val first: KtDeclaration = declarations.first()

    /** Stands for the member in its identity, and in a message when there is no [region]. */
    val main: KtDeclaration = if (region == null) block?.main ?: first else declarations.first { it !in leadingHelpers }

    /** The functions that decide on which side of the block another declaration of its region stands. */
    val functions: List<KtNamedFunction> = block?.functions.orEmpty() - leadingHelpers
    val offset = (functions.firstOrNull() ?: first).startOffsetSkippingComments

    /** Whether [other] may stand between the functions of this region, because it has the same section. Then nothing can go next to it. */
    fun surrounds(other: FileMember): Boolean = other != this && other.section == section && region?.contains(other.first) == true &&
        functions.any { it.startOffsetSkippingComments < other.offset } && functions.any { it.startOffsetSkippingComments > other.offset }

    fun misplaces(other: FileMember): Boolean = block != null && other.section != section &&
        region?.misplaces(other.first, functions, belongsBelow = other.section > section) == true
}

/** What [member] has to do to stand in its place: go below [anchor] when it [isDown], and else above it. */
private class FileMove(
    val member: FileMember,
    val anchor: FileMember,
    val isDown: Boolean,
    /** Whether the anchor is the region around the member, which has it between its functions. */
    val isAround: Boolean,
)

/** Where something goes: next to the whole [region], or to [next] itself. The [strays] would then be on the wrong side, so they leave. */
private class Destination(
    val isBelow: Boolean,
    val next: KtDeclaration,
    val region: Region?,
    val strays: List<KtDeclaration> = emptyList(),
    val isDirect: Boolean = false,
) {
    val side = if (isBelow) "below" else "above"

    /** What the moved declarations join, so that the regions around it do not get empty. */
    val joined: KtDeclaration? = next.takeIf { region == null }
}

/** The members by whether they stay. */
private class FileArrangement(
    all: List<FileMember>,
    private val regions: Regions,
    private val order: FunctionOrder,
) {
    private val members = all.filterNot { member -> all.any { it.surrounds(member) } }

    /** The members that a region misplaces, each with that region. */
    private val betweenFunctions = members.mapNotNull { member -> members.find { it.misplaces(member) }?.let { member to it } }.toMap()
    private val inPlace = inOrder(members - betweenFunctions.keys) { it.section.ordinal }
    private val blocksInPlace = inPlace.mapNotNull { it.block }
    val moves: List<FileMove> = (members - inPlace.toSet()).map { moveOf(it) }

    fun overloadPlaceOf(member: FileMember): OverloadPlace? = member.block?.let { order.placeIn(blocksInPlace, it) }

    fun destinationOf(move: FileMove): Destination {
        val (next, region) = edgeOf(move.anchor, move.isDown) { move.member.first !in it }
        val offset = next.startOffsetSkippingComments
        val neighbor = (inPlace - move.anchor).let { others ->
            if (move.isDown) others.find { it.offset > offset } else others.findLast { it.offset < offset }
        }?.takeIf { if (move.isDown) it.section >= move.member.section else it.section <= move.member.section }
        return when {
            region == null || neighbor == null || neighbor.first !in region -> Destination(move.isDown, next, region)

            move.member.block != null -> besideRegion(region, next, move.member.section, move.isDown)

            // A type or a preview can go into the region, next to another one there.
            move.anchor.block == null -> Destination(move.isDown, next, region = null)

            else -> Destination(!move.isDown, neighbor.first, region = null)
        }
    }

    fun destinationOf(place: OverloadPlace, section: FileSection): Destination {
        val strays = place.region?.let { straysIn(it, section, place.goesBelow) }.orEmpty()
        return Destination(place.goesBelow, place.overload, place.region, strays, isDirect = true)
    }

    /** The place for one [function] that leaves its region or its overloads: with other overloads, or in the section of its band. */
    fun placeOutside(function: KtNamedFunction, section: FileSection): Destination {
        order.placeOutside(blocksInPlace, function)?.let { return destinationOf(it, section) }

        val others = inPlace.filter { it.region != null || function !in it.declarations }
        val above = others.lastOrNull { it.section <= section }
        val anchor = above ?: others.firstOrNull()
        val (next, region) = anchor?.let { edgeOf(it, above != null) { true } } ?: (function to regions.pathTo(function).firstOrNull())
        val neighbor = others.getOrNull(others.indexOf(anchor) + 1)
        return when {
            region != null && above != null && neighbor != null && neighbor.first in region -> besideRegion(region, next, section, true)
            else -> Destination(isBelow = above != null || anchor == null, next, region)
        }
    }

    /**
     * The blocks in the order that the [moves] lead to. So overloads that a region separates are reported together with its position.
     * A function that goes to its overloads is not among them.
     */
    fun blocksAfterMoves(): List<FunctionBlock> {
        val result = inPlace.toMutableList()
        val (down, up) = moves.filter { it.member.block != null && overloadPlaceOf(it.member) == null }.partition { it.isDown }
        for (move in up + down.asReversed()) {
            val destination = destinationOf(move)
            fun isNext(member: FileMember) = destination.next in member.declarations || destination.region?.contains(member.first) == true
            val index = if (destination.isBelow) result.indexOfLast { isNext(it) } + 1 else result.indexOfFirst { isNext(it) }
            result.add(index.coerceAtLeast(0), move.member)
        }
        return result.mapNotNull { it.block }
    }

    private fun moveOf(member: FileMember): FileMove {
        val around = betweenFunctions[member]
        val candidates = (inPlace + listOfNotNull(around)).distinct().sortedBy { it.offset }
        val above = candidates.lastOrNull { it.section < member.section && (member.offset < it.offset || it == around) }
        val anchor = above ?: candidates.first { it.section > member.section }
        return FileMove(member, anchor, isDown = above != null, isAround = anchor == around)
    }

    /** Functions can't go into a [region]. So they go to the side of it where the fewest others, and no functions, have to make room. */
    private fun besideRegion(region: Region, next: KtDeclaration, section: FileSection, isDown: Boolean): Destination {
        val functions = inPlace.find { it.block != null && it.region == region }?.section
        val sides = listOf(isDown, !isDown).filter { isBelow ->
            functions == null || functions == section || (functions < section) == isBelow
        }
        val isBelow = sides.minBy { straysIn(region, section, it).size }
        return Destination(isBelow, next, region, straysIn(region, section, isBelow))
    }

    private fun straysIn(region: Region, section: FileSection, isBelow: Boolean): List<KtDeclaration> =
        members.filter { it.block == null && it.first in region && if (isBelow) it.section > section else it.section < section }
            .sortedBy { it.section }.map { it.first }

    /** The declaration at the edge of [member], and the outermost region around it that counts by [isOutside]. */
    private fun edgeOf(member: FileMember, isLower: Boolean, isOutside: (Region) -> Boolean): Pair<KtDeclaration, Region?> {
        val edge = if (isLower) member.declarations.last() else member.declarations.first()
        return edge to regions.pathTo(edge).firstOrNull(isOutside)
    }
}

/** How the messages call the declarations and regions of a file. */
private class FileNames(
    private val declarations: List<KtDeclaration>,
    private val regions: Regions,
    private val owner: FileOwner,
    private val roles: Map<KtDeclaration, DeclarationRole>,
) {
    private val overloadedNames = declarations.filterIsInstance<KtNamedFunction>()
        .groupingBy { it.name }.eachCount().filterValues { it > 1 }.keys

    /** The parameter types only where the file has overloads, because the name alone is easier to read. */
    fun shown(declaration: KtDeclaration): String = when {
        declaration !is KtNamedFunction -> "`${(declaration as? KtNamedDeclaration)?.name}`"
        declaration.name in overloadedNames -> "`${declaration.label}`"
        else -> "`${declaration.callableName}()`"
    }

    fun shown(region: Region): String {
        val inside = declarations.filter { it in region }
        val start = inside.find { it is KtNamedFunction } ?: inside.firstOrNull()
        return (if (region.name.isEmpty()) "the region without a name" else "the region `${region.name}`") +
            if (start != null && regions.hasTwin(region)) " that starts with ${shown(start)}" else ""
    }

    fun shown(member: FileMember): String = member.region?.let { shown(it) } ?: shown(member.main)

    fun shown(declarations: List<KtDeclaration>): String = listed(declarations.map { shown(it) })

    fun listed(names: List<String>): String =
        if (names.size < 2) names.joinToString() else names.dropLast(1).joinToString() + " and " + names.last()

    fun described(member: FileMember): String =
        "${shown(member)}, ${if (member.region == null) nounOf(member.main) else groupNounOf(member)},"

    fun nounOf(declaration: KtDeclaration): String = when {
        declaration in owner.main -> "the main declaration"
        declaration in owner.implementations -> "the implementation of ${shown(owner.main.first())}"
        roles[declaration] == DeclarationRole.PREVIEW -> if (declaration is KtNamedFunction) "a preview" else "a preview provider"
        declaration is KtNamedFunction -> visibilityOf(declaration).let { if (it == "internal") "an $it function" else "a $it function" }
        roles[declaration] == DeclarationRole.ERROR_TEMPLATE -> "an error template"
        owner.main.isEmpty() -> "a type"
        else -> "a supporting type"
    }

    fun visibilityOf(function: KtNamedFunction, band: FunctionBand = FunctionBand.of(function)): String = when (band) {
        FunctionBand.PUBLIC -> "public"
        FunctionBand.INTERNAL_OR_PROTECTED -> "internal"
        FunctionBand.PRIVATE -> "private"
    }

    private fun groupNounOf(member: FileMember): String = when {
        member.section == FileSection.MAIN -> "the group with the main declaration"
        member.block != null -> "a group of ${visibilityOf(member.block.main, member.block.band)} functions"
        member.section == FileSection.PREVIEWS -> "a group of previews"
        else -> "a group of types"
    }
}

/** Writes how to fix a problem: what has to move, where it goes, what makes room for it, and which regions that empties. */
private class FileFixText(
    private val names: FileNames,
    private val declarations: List<KtDeclaration>,
    private val regions: Regions,
    private val arrangement: FileArrangement,
    private val sectionOf: (KtNamedFunction) -> FileSection,
) {
    fun fixOf(move: FileMove): String {
        val member = move.member
        arrangement.overloadPlaceOf(member)?.let { return joinOverloads(checkNotNull(member.block).functions, it, member.section) }

        // A region moves without its other declarations, because each of them has a place of its own.
        val others = member.region?.let { region -> declarations.filter { it in region && it !in member.declarations } }.orEmpty()
        val moved = if (member.region == null) names.shown(member.declarations) else names.shown(member.region)
        val without = if (others.isEmpty()) "" else " without ${names.shown(others)}"
        val destination = arrangement.destinationOf(move)
        val edge = member.region?.let { names.shown(it) }
            ?: names.shown(if (destination.isBelow) member.declarations.last() else member.first)
        val isHelper = member.section == FileSection.PRIVATE && member.region == null
        return "move $moved$without ${shown(destination, edge)}" +
            deletion(member.declarations + destination.strays, destination.joined, member.region) +
            if (isHelper && move.isDown && move.anchor.block != null) REGION_HINT else ""
    }

    fun joinOverloads(moving: List<KtNamedFunction>, place: OverloadPlace, section: FileSection): String {
        val joining = moving - place.leaving.toSet()
        val destination = arrangement.destinationOf(place, section)
        val leaving = place.leaving.map { it to arrangement.placeOutside(it, sectionOf(it)) }
        return "move ${names.shown(joining)} ${shown(destination, names.shown(if (place.goesBelow) joining.last() else joining.first()))}" +
            leaving.joinToString("") { (function, to) -> ", and ${names.shown(function)} ${shown(to, names.shown(function))}" } +
            deletion(moving + destination.strays + leaving.flatMap { it.second.strays }, destination.joined)
    }

    fun leaveRegion(function: KtNamedFunction, region: Region): String {
        val destination = arrangement.placeOutside(function, sectionOf(function))
        return "move ${names.shown(function)} out of ${names.shown(region)}, ${shown(destination, names.shown(function))}" +
            deletion(destination.strays + function, destination.joined)
    }

    /** What to do about the regions that a move of [moving] next to [next] empties. The [keeping] region moves with them. */
    fun deletion(moving: List<KtDeclaration>, next: KtDeclaration?, keeping: Region? = null): String {
        val emptied = regions.emptiedBy(moving, next, keeping)
        if (emptied.isEmpty()) return ""
        return ", and delete ${names.listed(emptied.map { names.shown(it) })}, which ${if (emptied.size == 1) "is" else "are"} then empty"
    }

    /** [edge] is what the strays go next to: the outer end of what moves. */
    private fun shown(destination: Destination, edge: String): String {
        val target = destination.region?.let { names.shown(it) } ?: names.shown(destination.next)
        val strays = destination.strays.ifEmpty { null }
            ?.let { ", and ${names.shown(it)} out of that region, ${destination.side} $edge" }.orEmpty()
        return (if (destination.isDirect) "directly " else "") + "${destination.side} $target$strays"
    }

    private companion object {
        const val REGION_HINT = ", or put it below the function it helps and wrap both in `// region <Name>` and `// endregion`"
    }
}

/** Finds the problems in one file. Members of its classes are not among them. */
private class FileLayout(
    private val file: KtFile,
    useCases: UseCaseContracts,
) {
    private val name = "`${file.name}`"
    private val baseName = file.name.substringBefore('.')
    private val declarations = file.declarations
    private val regions = parseRegions(file)
    private val roles = declarations.associateWith { DeclarationRole.of(it) }
    private val owner = FileOwnerFinder(file, baseName, roles, useCases).find()
    private val names = FileNames(declarations, regions, owner, roles)

    /** Previews are not among them, because they have a section of their own. */
    private val functions = declarations.filterIsInstance<KtNamedFunction>().filter { roles[it] != DeclarationRole.PREVIEW }

    /** The main composable takes the band of its region, so it is never the one that has to leave. */
    private val mainBands: Map<KtNamedFunction, FunctionBand> = functions.filter { it in owner.main }.associateWith { main ->
        val group = regions.pathTo(main).firstOrNull()?.let { region -> functions.filter { it in region } } ?: listOf(main)
        group.minOf { FunctionBand.of(it) }
    }
    private val order = FunctionOrder(functions, regions, ::bandOf)

    /** Set when types and composables are both visible and none is the main one. Then the types may stand on either side of those. */
    private val sectionOfTypes: FileSection? = functions
        .filter { owner.main.isEmpty() && roles[it] == DeclarationRole.COMPOSABLE }
        .minOfOrNull { FunctionBand.of(it) }?.takeIf { it != FunctionBand.PRIVATE }?.toSection()

    private val arrangement: FileArrangement
    private val fixes: FileFixText

    init {
        val leadingHelpers = order.regionProblems.filter { it.kind == RegionContentProblem.Kind.STARTS_WITH_HELPER }
            .flatMap { it.functions }.toSet()
        val blocks = order.blocks.map { FileMember(sectionOf(it), it.functions, it.region, it, leadingHelpers) }
        arrangement = FileArrangement((blocks + typesAndPreviews()).sortedBy { it.offset }, regions, order)
        fixes = FileFixText(names, declarations, regions, arrangement) { FunctionBand.of(it).toSection() }
    }

    fun problems(): List<FileProblem> =
        regions.problems.map { FileProblem("region marker ${it.identity}", it.marker, file, it.messageIn(name)) } +
            listOfNotNull(owner.misnamed?.let { misnamed(it) }) +
            arrangement.moves.map { position(it) } +
            order.regionProblems.map { regionContent(it) } +
            order.separatedOverloads(arrangement.blocksAfterMoves()).map { overload(it) }

    private fun typesAndPreviews(): List<FileMember> {
        val sections = declarations.filter { it !in functions }.associateWith { sectionOf(it) }
        val groups = regions.roots.filter { region ->
            val inside = declarations.filter { it in region }
            inside.isNotEmpty() && inside.map { sections[it] }.distinct().singleOrNull() != null
        }
        val (grouped, single) = sections.keys.partition { declaration -> groups.any { declaration in it } }
        return groups.map { region -> grouped.filter { it in region }.let { FileMember(checkNotNull(sections[it.first()]), it, region) } } +
            single.mapNotNull { declaration -> sections[declaration]?.let { FileMember(it, listOf(declaration), region = null) } }
    }

    /** Null when nothing says where the declaration belongs. */
    private fun sectionOf(declaration: KtDeclaration): FileSection? = when {
        roles[declaration] == DeclarationRole.PREVIEW -> FileSection.PREVIEWS
        declaration in owner.main -> FileSection.MAIN
        declaration !is KtClassOrObject || roles[declaration] == DeclarationRole.UNKNOWN -> null
        declaration in owner.implementations -> FileSection.IMPLEMENTATION
        roles[declaration] != DeclarationRole.ERROR_TEMPLATE -> sectionOfTypes ?: FileSection.RELATED_TYPES
        declaration.name == baseName -> null
        else -> sectionOfTypes ?: FileSection.ERROR_TEMPLATES
    }

    /** A region with a later overload of the main composable among other functions is an ordinary group. */
    private fun sectionOf(block: FunctionBlock): FileSection {
        val operations = block.functions.filter { FunctionBand.of(it) != FunctionBand.PRIVATE }
        val hasOnlyMain = operations.isNotEmpty() && operations.all { it in owner.main }
        val isMain = hasOnlyMain || mainBands.keys.firstOrNull() in block.functions
        return if (isMain) FileSection.MAIN else block.band.toSection()
    }

    private fun bandOf(function: KtNamedFunction): FunctionBand? =
        if (roles[function] == DeclarationRole.UNKNOWN) null else mainBands[function] ?: FunctionBand.of(function)

    private fun FunctionBand.toSection(): FileSection = when (this) {
        FunctionBand.PUBLIC -> FileSection.PUBLIC
        FunctionBand.INTERNAL_OR_PROTECTED -> FileSection.INTERNAL
        FunctionBand.PRIVATE -> FileSection.PRIVATE
    }

    private fun misnamed(problem: FileOwner.Misnamed): FileProblem {
        val main = names.shown(problem.main)
        val subject = problem.namesake?.let { "$name is named after ${names.shown(it)}, but its" }
            ?: "$name has the name of none of its types, and its"
        val hint = if (file.hasVisibleCallable()) {
            " by hand, after a check of its Swift callers: " +
                "the rename also changes the Swift entry point of its top-level functions and properties"
        } else {
            ""
        }
        val message = "$subject main declaration is $main. " +
            "Why: the name of a file should lead a reader to its main declaration. " +
            "Fix: rename the file to `${problem.main.name}${file.name.removePrefix(baseName)}`$hint."
        return FileProblem("file name ${problem.main.label}", problem.main.nameElement(), problem.main, message)
    }

    private fun position(move: FileMove): FileProblem {
        val member = move.member
        val neighbor = if (move.isAround) {
            val function = if (move.isDown) move.anchor.functions.last() else move.anchor.functions.first()
            "${names.shown(function)}, ${names.nounOf(function)},"
        } else {
            names.described(move.anchor)
        }
        val message = "${names.described(member).replaceFirstChar { it.uppercase() }} stands ${if (move.isDown) "above" else "below"} " +
            "$neighbor in $name. $ORDER_WHY Fix: ${fixes.fixOf(move)}."
        // A region has its first declaration too, because another region can have the same name, now or later.
        val identity = member.region?.let { "region ${it.name} ${member.main.label}" } ?: member.main.label
        return FileProblem("position $identity", member.region?.start ?: member.main.nameElement(), member.main, message)
    }

    private fun regionContent(problem: RegionContentProblem): FileProblem {
        val function = "${names.shown(problem.function)}, ${names.nounOf(problem.function)},"
        val region = names.shown(problem.region)
        val message = when (problem.kind) {
            RegionContentProblem.Kind.STARTS_WITH_HELPER ->
                "$function starts $region in $name. Why: a reader should meet the operation before its details. " +
                    "Fix: move ${names.shown(problem.functions)} below ${names.shown(problem.anchor)}" +
                    "${fixes.deletion(problem.functions, problem.anchor)}."

            RegionContentProblem.Kind.OTHER_BAND ->
                "$function is in $region of $name, which holds ${names.visibilityOf(problem.anchor)} functions. " +
                    "Why: a region counts as one block in the order of the file, so it can't hold two of its sections. " +
                    "Fix: ${fixes.leaveRegion(problem.function, problem.region)}."
        }
        return problem("region content", problem.function, message)
    }

    private fun overload(problem: SeparatedOverload): FileProblem {
        val section = checkNotNull(order.blocks.find { problem.function in it.functions }).let { sectionOf(it) }
        val message = "${names.shown(problem.function)} is separated from its overload ${names.shown(problem.overload)} in $name. " +
            "Why: a reader who finds one overload takes it for the only one. " +
            "Fix: ${fixes.joinOverloads(problem.moving, problem.place, section)}."
        return problem("overload", problem.function, message)
    }

    private fun problem(kind: String, function: KtNamedFunction, message: String) =
        FileProblem("$kind ${function.label}", function.nameElement(), function, message)

    private fun KtDeclaration.nameElement(): PsiElement = (this as? KtNamedDeclaration)?.nameIdentifier ?: this

    private companion object {
        const val ORDER_WHY = "Why: a reader opens a file for its main declaration and reads down to the details, " +
            "so what stands out of this order hides what the file is for."
    }
}
