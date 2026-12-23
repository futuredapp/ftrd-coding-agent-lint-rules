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
import app.futured.lint.detekt.layout.isVisible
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
 * With one visible type, ktlint's `standard:filename` does. It leaves out a file where a visible function has the type
 * only among its parameters or in an inferred return type, so this rule reports that, when all visible functions are about
 * the type and it is no model. A platform suffix such as `.android.kt` does not count.
 *
 * A named region, `// region Name` to `// endregion`, works as in [ClassMemberOrder]: it may keep private helpers next to their
 * operations, and counts as one block. It moves no preview ahead of production code, and no supporting type ahead of its owner.
 * A region with types only, or with previews only, moves as a whole. The rule also reports malformed markers at file scope,
 * and overloads that do not stand together. Members of a class belong to [ClassMemberOrder].
 *
 * All fixes of one report lead to one layout, see [FileTarget]. So they fit together in any order.
 *
 * A top-level property never has to move, because that can change the initialization. A type alias may stand anywhere too.
 *
 * The rule runs without type resolution too, in code that only iOS compiles, and checks everything that needs no types there.
 *
 * Known gaps, where the rule stays silent:
 * - A function with an annotation that does not resolve, because it may be a preview. An explicit import of `@Composable`
 *   or `@Preview` is enough to tell, and so is its full name in the code.
 * - A class with a supertype that does not resolve, because it may be a preview provider.
 * - The place of a type against the visible composables of a file, when neither has the name of the file.
 *   The types still stand above the other functions.
 * - The main declaration when the name of the file and the relation of the types point to different ones,
 *   such as `UserMapper` and `User` in `User.kt`. The functions and previews are still checked.
 * - The order inside one section, such as arguments before results, and preview providers against previews.
 * - The place of the main composable inside its own region, because the region is the unit.
 * - A template that the file is named after, when no regular type owns it.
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

    /** Then error templates have no place of their own among the types either. */
    private val hasFreeTypes: Boolean get() = owner.main.isEmpty() && functions.any { it.isVisible() && isFreeComposable(it) }
    private val names = FileNames(declarations, regions, owner, roles)

    /** Previews are not among them, because they have a section of their own. */
    private val functions = declarations.filterIsInstance<KtNamedFunction>().filter { roles[it] != DeclarationRole.PREVIEW }

    /** The main composable takes the band of its region, so it is never the one that has to leave. */
    private val mainBands: Map<KtNamedFunction, FunctionBand> = functions.filter { it in owner.main }.associateWith { main ->
        val group = regions.pathTo(main).firstOrNull()?.let { region -> functions.filter { it in region } } ?: listOf(main)
        group.minOf { FunctionBand.of(it) }
    }
    private val order = FunctionOrder(
        functions,
        regions,
        leadingRegion = mainBands.keys.firstOrNull()?.let { regions.pathTo(it).firstOrNull() },
        bandOf = ::bandOf,
    )

    /** The functions that do not stay in their region, so they do not tell what that is for. */
    private val departing: Set<KtNamedFunction> = order.regionProblems.flatMap { it.functions }.toSet() +
        order.separatedOverloads(order.blocks).flatMap { it.moving }.filter { regions.pathTo(it).isNotEmpty() }
    private val arrangement: FileArrangement
    private val target: FileTarget
    private val moves: List<FileMove>
    private val fixes: FileFixText

    init {
        val displaced = order.regionProblems.flatMap { it.functions }.toSet()
        val freeBand = lowestFreeBand(displaced)
        val blocks = order.blocks.map { block ->
            val isFree = freeBand != null && block.band <= freeBand && operationsOf(block, displaced).all { isFreeComposable(it) }
            FileMember(sectionOf(block), block.functions, block.region, block, displaced, isFree && block.band != FunctionBand.PRIVATE)
        }
        val members = (blocks + typesAndPreviews()).sortedBy { it.offset }
        arrangement = FileArrangement(members)
        target = FileTarget(declarations, regions, order, members, arrangement)
        moves = arrangement.moves.filter { target.moves(it.member) }
        val reported = moves.flatMap { it.member.declarations } + displaced + target.separatedOverloads.flatMap { it.moving }
        fixes = FileFixText(names, declarations, regions, target, reported.toSet())
    }

    fun problems(): List<FileProblem> =
        regions.problems.map { FileProblem("region marker ${it.identity}", it.marker, file, it.messageIn(name)) } +
            listOfNotNull(owner.misnamed?.let { misnamed(it) }) +
            moves.map { position(it) } +
            order.regionProblems.map { regionContent(it) } +
            target.separatedOverloads.map { overload(it) }

    /**
     * Without a main declaration the types may stand on either side of the visible composables, but above the other functions.
     * So a composable below those stands below the types too. Null when no composable is free.
     */
    private fun lowestFreeBand(displaced: Set<KtNamedFunction>): FunctionBand? {
        if (owner.main.isNotEmpty() || functions.none { it.isVisible() && isFreeComposable(it) }) return null
        val others = order.blocks.filter { block -> operationsOf(block, displaced).any { !isFreeComposable(it) } }.map { it.band } +
            displaced.filter { !isFreeComposable(it) }.map { FunctionBand.of(it) }
        return others.minOrNull() ?: FunctionBand.PRIVATE
    }

    private fun operationsOf(block: FunctionBlock, displaced: Set<KtNamedFunction>): List<KtNamedFunction> =
        block.functions.filter {
            it !in displaced && roles[it] != DeclarationRole.UNKNOWN &&
                (it.isVisible() || block.band == FunctionBand.PRIVATE)
        }

    /** Not one with an ordinary overload, because the two belong together. */
    private fun isFreeComposable(function: KtNamedFunction): Boolean =
        functions.filter { it.name == function.name }.all { roles[it] == DeclarationRole.COMPOSABLE }

    private fun typesAndPreviews(): List<FileMember> {
        val sections = declarations.filter { it !in functions }.associateWith { sectionOf(it) }
        val groups = regions.roots.filter { region ->
            val inside = declarations.filter { it in region }
            inside.isNotEmpty() && inside.map { sections[it] }.distinct().singleOrNull() != null
        }
        val (grouped, single) = sections.keys.partition { declaration -> groups.any { declaration in it } }
        return groups.map { region -> grouped.filter { it in region }.let { FileMember(checkNotNull(sections[it.first()]), it, region) } } +
            single.mapNotNull { declaration -> sections[declaration]?.let { FileMember(it, listOf(declaration)) } }
    }

    /** Null when nothing says where the declaration belongs. */
    private fun sectionOf(declaration: KtDeclaration): FileSection? = when {
        roles[declaration] == DeclarationRole.PREVIEW -> FileSection.PREVIEWS
        declaration in owner.main -> FileSection.MAIN
        declaration !is KtClassOrObject || roles[declaration] == DeclarationRole.UNKNOWN -> null
        declaration in owner.implementations -> FileSection.IMPLEMENTATION
        roles[declaration] != DeclarationRole.ERROR_TEMPLATE || hasFreeTypes -> FileSection.RELATED_TYPES
        declaration.name == baseName && owner.misnamed == null -> null
        else -> FileSection.ERROR_TEMPLATES
    }

    /** A region with a later overload of the main composable among other functions is an ordinary group. */
    private fun sectionOf(block: FunctionBlock): FileSection {
        val operations = block.functions.filter { FunctionBand.of(it) != FunctionBand.PRIVATE && it !in departing }
        val hasOnlyMain = operations.isNotEmpty() && operations.all { it in owner.main }
        val isMain = hasOnlyMain || mainBands.keys.firstOrNull() in block.functions
        return if (isMain) FileSection.MAIN else block.band.toSection()
    }

    private fun bandOf(function: KtNamedFunction): FunctionBand? =
        if (roles[function] == DeclarationRole.UNKNOWN) null else mainBands[function] ?: FunctionBand.of(function)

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
            "$neighbor in $name. $ORDER_WHY Fix: ${fixes.fixOf(member.declarations, member.region)}${helperHint(move)}."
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
                    "Fix: ${fixes.fixOf(problem.functions)}."

            RegionContentProblem.Kind.OTHER_BAND ->
                "$function is in $region of $name, which holds ${contentOf(problem)}. " +
                    "Why: a region counts as one block in the order of the file, so it can't hold two of its sections. " +
                    "Fix: ${fixes.fixOf(problem.functions, leaving = problem.region)}."
        }
        return problem("region content", problem.function, message)
    }

    /** The main declaration can have another visibility than the functions that set the band of its region. */
    private fun contentOf(problem: RegionContentProblem): String {
        val band = checkNotNull(bandOf(problem.anchor))
        val inside = functions.filter { it in problem.region && bandOf(it) == band }
        val main = inside.find { it in owner.main && FunctionBand.of(it) != band }
        val others = "${names.visibilityOf(problem.anchor, band)} functions"
        return if (main == null) others else "$others and ${names.shown(main)}, the main declaration"
    }

    private fun helperHint(move: FileMove): String {
        val isHelper = move.member.section == FileSection.PRIVATE && move.member.region == null
        return if (isHelper && move.isDown && move.anchor.block != null) REGION_HINT else ""
    }

    private fun overload(problem: SeparatedOverload): FileProblem {
        val message = "${names.shown(problem.function)} is separated from its overload ${names.shown(problem.overload)} in $name. " +
            "Why: a reader who finds one overload takes it for the only one. " +
            "Fix: ${fixes.fixOf(problem.moving)}."
        return problem("overload", problem.function, message)
    }

    private fun problem(kind: String, function: KtNamedFunction, message: String) =
        FileProblem("$kind ${function.label}", function.nameElement(), function, message)

    private fun KtDeclaration.nameElement(): PsiElement = (this as? KtNamedDeclaration)?.nameIdentifier ?: this

    private companion object {
        const val REGION_HINT = ", or put it below the function it helps and wrap both in `// region <Name>` and `// endregion`"
        const val ORDER_WHY = "Why: a reader opens a file for its main declaration and reads down to the details, " +
            "so what stands out of this order hides what the file is for."
    }
}
