package app.futured.lint.detekt

import app.futured.lint.detekt.layout.ClassContracts
import app.futured.lint.detekt.layout.FunctionBand
import app.futured.lint.detekt.layout.FunctionBlock
import app.futured.lint.detekt.layout.FunctionOrder
import app.futured.lint.detekt.layout.OverrideOwner
import app.futured.lint.detekt.layout.Region
import app.futured.lint.detekt.layout.RegionContentProblem
import app.futured.lint.detekt.layout.Regions
import app.futured.lint.detekt.layout.SingleInterfaceUseCase
import app.futured.lint.detekt.layout.UseCaseContracts
import app.futured.lint.detekt.layout.callableName
import app.futured.lint.detekt.layout.inOrder
import app.futured.lint.detekt.layout.label
import app.futured.lint.detekt.layout.parseRegions
import com.intellij.psi.PsiElement
import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Location
import dev.detekt.api.Rule
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtClassBody
import org.jetbrains.kotlin.psi.KtClassInitializer
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtEnumEntry
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtObjectDeclaration
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtSecondaryConstructor
import org.jetbrains.kotlin.psi.psiUtil.containingClassOrObject
import org.jetbrains.kotlin.psi.psiUtil.parentsWithSelf
import org.jetbrains.kotlin.psi.psiUtil.startOffsetSkippingComments

/**
 * The members of a class, interface or named object stand in this order, and empty sections are skipped:
 *
 * 1. properties and `init` blocks, in the order they have
 * 2. secondary constructors
 * 3. the type's own public functions
 * 4. the regions with the implementation of its interfaces
 * 5. internal and protected functions
 * 6. private functions
 * 7. nested types, such as `Args`
 * 8. the companion object
 *
 * Nested types follow the same order. Primary constructor parameters and enum entries stay where they are.
 *
 * A named region, `// region Name` to `// endregion`, may keep private helpers next to each of its operations. It counts as one block,
 * at the position of its first function. It hides nothing else: a property, a nested type or a function of another section
 * between the functions of a region is still out of place.
 * The rule also reports malformed markers in a class body, and overloads that do not stand together.
 *
 * Properties and `init` blocks never have to move, because moving one across another can change what the class does.
 * When a function stands between them, the function moves.
 *
 * An override that only a superclass declares belongs to the functions of its visibility.
 * An override from an interface belongs in the region of that interface, and `InterfaceImplementationRegion` says so.
 * This rule checks only where an existing region stands against the other sections, and skips the overrides outside one.
 * The exception is a class whose only interface is a use case contract, see [SingleInterfaceUseCase]: `execute` or `build`
 * is its first function. The contracts are set in `futured` › `useCaseContracts`, see [UseCaseContracts].
 *
 * The rule runs without type resolution too, in code that only iOS compiles, and checks everything that needs no types there.
 *
 * Known gaps, where the rule stays silent:
 * - An override of a type that does not resolve, because it may come from an interface or from the superclass.
 *   So `execute` of a use case in `iosMain` is not checked.
 * - The functions in a region whose name fits two interfaces of the class.
 * - Helpers next to interface overrides in a region that is not named after the interface, and the content of an interface region.
 * - A less visible overload directly next to its more visible one, with no declaration and no region between them.
 * - Private helpers that a missing marker may have left outside their region. The marker is reported.
 * - Nested type aliases, and code in local classes, anonymous objects, enum entries and scripts.
 *
 * detekt's own `ClassOrdering` has other sections, so do not switch it on next to this rule.
 */
class ClassMemberOrder(
    config: Config = Config.empty,
) : Rule(config, DESCRIPTION) {

    private val useCases by lazy(LazyThreadSafetyMode.NONE) { UseCaseContracts.from(config) }

    override fun visitKtFile(file: KtFile) {
        if (!file.isScript()) file.declarations.filterIsInstance<KtClassOrObject>().forEach { check(it) }
    }

    private fun check(klass: KtClassOrObject) {
        val body = klass.body ?: return
        val identities = mutableMapOf<String, Int>()
        ClassLayout(klass, body, useCases).problems().sortedBy { it.location.textRange.startOffset }.forEach { problem ->
            // Two regions can have one name. Without the number, a baseline entry for one would hide the other.
            val number = identities.merge(problem.identity, 1, Int::plus) ?: 1
            val signature = "${klass.path()}$${problem.identity}" + if (number > 1) " #$number" else ""
            report(Finding(Entity(signature, Location.from(problem.location), problem.element), problem.message))
        }
        body.declarations.filterIsInstance<KtClassOrObject>().filter { it !is KtEnumEntry }.forEach { check(it) }
    }

    /** With the package, because a baseline knows a file by its name only, and two packages can hold equal files. */
    private fun KtClassOrObject.path(): String {
        val classes = parentsWithSelf.filterIsInstance<KtClassOrObject>().toList().asReversed().map { it.name.orEmpty() }
        val packageName = containingKtFile.packageFqName
        return (if (packageName.isRoot) classes else listOf(packageName.asString()) + classes).joinToString(".")
    }

    companion object {
        const val DESCRIPTION = "The members of a class have one order: state, entry points, details, nested types."
    }
}

/** A finding before it has its signature. [element] is where a `@Suppress` works, [location] what the report points to. */
private class LayoutProblem(
    val identity: String,
    val location: PsiElement,
    val element: KtElement,
    val message: String,
)

private enum class Section(
    val noun: String?,
    /** What a region in this section holds. */
    val functions: String = "public",
) {
    INITIALIZATION("a property"),
    CONSTRUCTORS(null),
    ENTRY_POINT("the entry point"),
    PUBLIC("a public function"),
    INTERFACES("the implementation of an interface"),
    INTERNAL_OR_PROTECTED("an internal or protected function", functions = "internal or protected"),
    PRIVATE("a private function", functions = "private"),
    NESTED_TYPES("a nested type"),
    COMPANION(null),
}

/** One thing that has a place in the order: a member, or a [region] with its [functions]. [first] is its first declaration. */
private class Member(
    val section: Section,
    val first: KtDeclaration,
    val region: Region? = null,
    val functions: List<KtNamedFunction> = emptyList(),
) {
    val offset = first.startOffsetSkippingComments

    fun isBefore(other: Member) = offset < other.offset

    /** Whether this is a region, and [other] stands in it on the wrong side of a function. */
    fun misplaces(other: Member): Boolean =
        other.section != section && region?.misplaces(other.first, functions, belongsBelow = other.section > section) == true
}

/** The members of a class by whether they stay. Those that [splitInitialization] stand above the last property or `init` block. */
private class Arrangement(
    val members: List<Member>,
) {
    val splitInitialization: List<Member>

    /** The members that a region [misplaces][Member.misplaces], each with that region. */
    val betweenFunctions: Map<Member, Member>
    val inPlace: List<Member>

    init {
        val lastInitialization = members.lastOrNull { it.section == Section.INITIALIZATION }
        // Properties and init blocks stay, so everything else above the last one has to move.
        val (splitting, rest) = members
            .partition { it.section != Section.INITIALIZATION && lastInitialization != null && it.isBefore(lastInitialization) }
        splitInitialization = splitting
        betweenFunctions = rest.filter { it.section != Section.INITIALIZATION }
            .mapNotNull { member -> members.find { it.misplaces(member) }?.let { member to it } }
            .toMap()
        inPlace = inOrder(rest - betweenFunctions.keys) { it.section.ordinal }
    }

    val outOfPlace: List<Member> get() = members - inPlace.toSet()
}

/** What [member] has to do to stand in its place: go below [anchor] when it [isDown], and else above it. */
private data class Move(
    val member: Member,
    val anchor: Member,
    val isDown: Boolean,
    /** The region that has the member between its functions, see [Arrangement.betweenFunctions]. */
    val around: Member?,
    val isSplitting: Boolean,
) {
    val direction = if (isDown) "below" else "above"

    /** Whether the region that has to move holds the anchor, a property. Then its functions above the anchor move inside the region. */
    val isInRegion = member.region != null && anchor.first in member.region
}

/** The move of the late properties and `init` blocks. [isSmaller] than moving the functions that split the initialization. */
private class LateInitialization(
    val text: String,
    val isSmaller: Boolean,
)

/** How the messages call the members of one class with these [functions]. */
private class MemberNames(
    functions: List<KtNamedFunction>,
    private val bandOf: (KtNamedFunction) -> FunctionBand?,
) {
    private val overloadedNames = functions.groupingBy { it.name }.eachCount().filterValues { it > 1 }.keys

    /** With its kind, `load()`, a public function, for example. */
    fun described(member: Member): String = with(member) {
        val noun = when {
            first is KtClassInitializer -> null
            region != null && section != Section.INTERFACES -> "a group of ${section.functions} functions"
            first is KtNamedFunction && section != Section.INTERFACES && section != Section.ENTRY_POINT -> nounOf(first)
            else -> section.noun
        }
        listOfNotNull(shown(member), noun).joinToString(", ") + if (noun != null) "," else ""
    }

    fun shown(member: Member, isLast: Boolean = false): String = with(member) {
        when {
            region != null -> shown(region)
            first is KtNamedFunction -> shown(first)
            first is KtClassInitializer -> if (isLast) "the final `init` block" else "the `init` block"
            first is KtSecondaryConstructor -> "the secondary constructor"
            section == Section.COMPANION -> "the companion object"
            else -> "`${first.name}`"
        }
    }

    fun shown(region: Region) = if (region.name.isEmpty()) "the region without a name" else "the region `${region.name}`"

    /** With the parameter types only where the class has overloads, because the name alone is easier to read. */
    fun shown(function: KtNamedFunction): String =
        if (function.name in overloadedNames) "`${function.label}`" else "`${function.callableName}()`"

    fun nounOf(declaration: KtDeclaration): String = when (declaration.writtenVisibility()) {
        "internal", "internal or protected" -> "an ${declaration.writtenVisibility()} function"
        else -> "a ${declaration.writtenVisibility()} function"
    }

    fun pluralNounOf(declaration: KtDeclaration) = "${declaration.writtenVisibility()} functions"

    private fun KtDeclaration.writtenVisibility(): String = when {
        hasModifier(KtTokens.INTERNAL_KEYWORD) -> "internal"
        hasModifier(KtTokens.PROTECTED_KEYWORD) -> "protected"
        else -> when ((this as? KtNamedFunction)?.let { bandOf(it) }) {
            FunctionBand.PRIVATE -> "private"
            FunctionBand.INTERNAL_OR_PROTECTED -> "internal or protected"
            else -> "public"
        }
    }
}

/** Finds the problems in the [body] of one class. Nested types are only members here. */
private class ClassLayout(
    private val klass: KtClassOrObject,
    private val body: KtClassBody,
    useCases: UseCaseContracts,
) {
    private val name = if (klass is KtObjectDeclaration && klass.isCompanion()) {
        "the companion object of `${klass.containingClassOrObject?.name}`"
    } else {
        "`${klass.name}`"
    }
    private val regions: Regions = parseRegions(body)
    private val contracts = ClassContracts.of(klass)
    private val functions = body.declarations.filterIsInstance<KtNamedFunction>()
    private val names = MemberNames(functions, ::bandOf)

    /** The functions in a region that is named after one of the interfaces, by that region. */
    private val interfaceRegions: Map<Region, List<KtNamedFunction>> = functions
        .mapNotNull { function -> interfaceRegionOf(function)?.let { it to function } }
        .groupBy({ it.first }, { it.second })

    /** `execute` or `build` of a use case. A region for its interface, which it does not need, brings the general rule back. */
    private val entryPoint: KtNamedFunction? =
        SingleInterfaceUseCase.entryPoint(contracts, useCases)?.takeIf { interfaceRegionOf(it) == null }
    private val isEntryPointFirst = entryPoint == functions.firstOrNull()

    private val order = FunctionOrder(
        functions.filter { interfaceRegionOf(it) == null && !isInAmbiguousRegion(it) },
        regions,
        ::bandOf,
    )

    fun problems(): List<LayoutProblem> {
        val arrangement = Arrangement(members())
        val blocksInPlace = order.blocks.filter { block -> arrangement.inPlace.any { it.first == block.first } }

        return regions.problems.map { LayoutProblem("region marker ${it.identity}", it.marker, klass, it.messageIn(name)) } +
            listOfNotNull(entryPoint?.takeIf { !isEntryPointFirst }?.let { lateEntryPoint(it) }) +
            arrangement.outOfPlace.map { position(it, arrangement) } +
            order.regionProblems.map { regionContent(it) } +
            order.separatedOverloads(blocksInPlace).map { overload(it.function, it.overload) }
    }

    private fun interfaceRegionOf(function: KtNamedFunction): Region? =
        regions.pathTo(function).find { it.name.isNotEmpty() && contracts.interfaceNamed(it.name) != null }

    /** Whether a region around [function] is named after two interfaces, so nobody can tell what belongs in it. */
    private fun isInAmbiguousRegion(function: KtNamedFunction): Boolean =
        regions.pathTo(function).any { it.name.isNotEmpty() && contracts.interfacesNamed(it.name).size > 1 }

    private fun bandOf(function: KtNamedFunction): FunctionBand? = when (contracts.ownerOf(function)) {
        null, OverrideOwner.Superclass -> contracts.bandOf(function)
        else -> FunctionBand.PUBLIC.takeIf { function == entryPoint && isEntryPointFirst }
    }

    private fun members(): List<Member> {
        val others = body.declarations.mapNotNull { declaration ->
            when (declaration) {
                is KtProperty, is KtClassInitializer -> Section.INITIALIZATION
                is KtSecondaryConstructor -> Section.CONSTRUCTORS
                is KtEnumEntry -> null
                is KtObjectDeclaration -> if (declaration.isCompanion()) Section.COMPANION else Section.NESTED_TYPES
                is KtClassOrObject -> Section.NESTED_TYPES
                else -> null
            }?.let { Member(it, declaration) }
        }
        val implementations = interfaceRegions.map { (region, inside) -> Member(Section.INTERFACES, inside.first(), region, inside) }
        val blocks = order.blocks.map { Member(sectionOf(it), it.first, it.region, it.functions) }
        return (others + implementations + blocks).sortedBy { it.offset }
    }

    private fun sectionOf(block: FunctionBlock): Section = when (block.band) {
        FunctionBand.PUBLIC -> if (entryPoint in block.functions) Section.ENTRY_POINT else Section.PUBLIC
        FunctionBand.INTERNAL_OR_PROTECTED -> Section.INTERNAL_OR_PROTECTED
        FunctionBand.PRIVATE -> Section.PRIVATE
    }

    private fun position(member: Member, arrangement: Arrangement): LayoutProblem {
        val move = moveOf(member, arrangement)
        val fix = fixOf(move, arrangement)
        val lateInitialization = if (move.isSplitting) lateInitialization(member, arrangement) else null
        val message = if (move.isSplitting && arrangement.inPlace.first().isBefore(member)) {
            "${subjectOf(move).capitalized()} splits the initialization of $name. $SPLIT_WHY " +
                "Fix: ${fix?.let { "$it, and keep the properties and `init` blocks in their order" } ?: lateInitialization?.text}."
        } else {
            val described = if (move.isInRegion) {
                "${names.shown(
                    member.functions.first(),
                )}, ${names.nounOf(member.first)},"
            } else {
                names.described(member)
            }
            "${described.capitalized()} stands ${if (move.isDown) "above" else "below"} ${neighborOf(move)} in $name. $ORDER_WHY " +
                "Fix: ${fix ?: lateInitialization?.text}."
        }
        val hint = lateInitialization?.takeIf { fix != null && it.isSmaller }?.let { " Or ${it.text}." }.orEmpty()
        val identity = "position " + (member.region?.let { "region ${it.name}" } ?: member.first.label)
        return LayoutProblem(identity, member.region?.start ?: member.first.nameElement(), member.first, message + hint)
    }

    private fun moveOf(member: Member, arrangement: Arrangement): Move {
        val around = arrangement.betweenFunctions[member]
        val candidates = (arrangement.inPlace + listOfNotNull(around)).distinct().sortedBy { it.offset }
        val above = candidates.lastOrNull { it.section < member.section && (member.isBefore(it) || it == around) }
        return Move(
            member,
            anchor = above ?: candidates.first { it.section > member.section },
            isDown = above != null,
            around,
            isSplitting = member in arrangement.splitInitialization,
        )
    }

    private fun subjectOf(move: Move) = if (move.isInRegion) names.shown(move.member.functions.first()) else names.shown(move.member)

    /** The member that shows what is wrong. For one between the functions of a region that is the function on its wrong side. */
    private fun neighborOf(move: Move): String {
        val around = move.around?.takeIf { it == move.anchor } ?: return names.described(move.anchor)
        val function = if (move.isDown) around.functions.last() else around.functions.first()
        return "${names.shown(function)}, ${names.nounOf(function)},"
    }

    /** Null when only the properties and `init` blocks can move, see [lateInitialization]. */
    private fun fixOf(move: Move, arrangement: Arrangement): String? {
        val (member, anchor) = move
        if (move.isInRegion) {
            val functionsAbove = member.functions.filter { it.startOffsetSkippingComments < anchor.offset }
            return "move ${functionsAbove.joinToString(" and ") { names.shown(it) }} below ${names.shown(anchor, isLast = true)}"
        }
        val region = anchor.region ?: regions.pathTo(anchor.first).firstOrNull { member.first !in it }
        return if (region == null) {
            "move ${movedPart(member, arrangement)} ${move.direction} ${names.shown(anchor, isLast = true)}${hintFor(move)}"
        } else {
            moveAround(region, move, arrangement)
        }
    }

    /**
     * The anchor stands in a [region] that does not hold the member. So the member goes to the side of the region where it belongs,
     * and what would then stand on its wrong side leaves the region.
     */
    private fun moveAround(region: Region, move: Move, arrangement: Arrangement): String? {
        val (member, anchor) = move
        val section = arrangement.members.filter { it.region != null && it.first in region }.maxOfOrNull { it.section } ?: anchor.section
        val belongsBelow = section <= member.section
        if (anchor.section == Section.INITIALIZATION && !belongsBelow) return null

        val side = if (belongsBelow) "below" else "above"
        val leaving = arrangement.inPlace
            .filter { it != member && it.region == null && it.first in region }
            .filter { if (belongsBelow) it.section > member.section else it.section < member.section }
            .joinToString(" and ") { names.shown(it) }
        val moved = movedPart(member, arrangement)
        return when {
            belongsBelow != move.isDown -> "move $leaving out of ${names.shown(region)}, $side ${names.shown(member)}"
            leaving.isEmpty() -> "move $moved $side ${names.shown(region)}${hintFor(move)}"
            else -> "move $moved $side ${names.shown(region)}, and $leaving out of that region, $side ${names.shown(member)}"
        }
    }

    /** A region moves without its other members, because each of them has a place of its own. */
    private fun movedPart(member: Member, arrangement: Arrangement): String {
        val hasOthers = arrangement.members.any { it.region == null && member.region != null && it.first in member.region }
        return if (hasOthers) "the functions of ${names.shown(member)}, with its markers," else names.shown(member)
    }

    /** A region allows a helper above another function, but not above a property. */
    private fun hintFor(move: Move): String {
        val isHelper = move.member.section == Section.PRIVATE && move.member.region == null
        val isAboveFunction = move.isDown && move.anchor.first is KtNamedFunction
        return if (isHelper && isAboveFunction && !move.isSplitting) REGION_HINT else ""
    }

    /**
     * The other way to join the initialization: move up the properties and `init` blocks below [member].
     * That is safe as long as they move together, because they pass functions and nested types only.
     */
    private fun lateInitialization(member: Member, arrangement: Arrangement): LateInitialization {
        val (late, early) = arrangement.inPlace.filter { it.section == Section.INITIALIZATION }.partition { member.isBefore(it) }
        val first = names.shown(late.first())
        val what = if (late.size == 1) first else "the ${late.size} properties and `init` blocks from $first on, in their order,"
        val target = if (early.isEmpty()) "to the top of the class" else "up to the other properties"
        return LateInitialization(
            "move $what $target, which keeps the order of the initialization",
            isSmaller = late.size < arrangement.splitInitialization.size,
        )
    }

    private fun lateEntryPoint(function: KtNamedFunction): LayoutProblem {
        val message = "${names.shown(function)} is not the first function of the use case $name. " +
            "Why: it is the only way in, so a reader starts there and reads the helpers after it. " +
            "Fix: move ${names.shown(function)} above ${names.shown(functions.first())}."
        return problem("position", function, message)
    }

    private fun regionContent(problem: RegionContentProblem): LayoutProblem {
        val function = names.shown(problem.function)
        val region = "the region `${problem.region.name}`"
        val message = when (problem.kind) {
            RegionContentProblem.Kind.STARTS_WITH_HELPER ->
                "$function, a private function, starts $region in $name. " +
                    "Why: a reader should meet the operation before its details. " +
                    "Fix: move $function below ${names.shown(problem.anchor)}."

            RegionContentProblem.Kind.OTHER_BAND ->
                "$function, ${names.nounOf(
                    problem.function,
                )}, is in $region of $name, which holds ${names.pluralNounOf(problem.anchor)}. " +
                    "Why: a region counts as one block in the order of the class, so it can't hold two of its sections. " +
                    "Fix: move $function out of the region to the ${names.pluralNounOf(problem.function)}, or into a region of its own."
        }
        return problem("region content", problem.function, message)
    }

    private fun overload(function: KtNamedFunction, overload: KtNamedFunction): LayoutProblem {
        val message = "${names.shown(function)} is separated from its overload ${names.shown(overload)} in $name. " +
            "Why: a reader who finds one overload takes it for the only one. " +
            "Fix: move ${names.shown(function)} directly below ${names.shown(overload)}."
        return problem("overload", function, message)
    }

    private fun problem(kind: String, function: KtNamedFunction, message: String) =
        LayoutProblem("$kind ${function.label}", function.nameElement(), function, message)

    private fun KtDeclaration.nameElement(): PsiElement = when (this) {
        is KtSecondaryConstructor -> getConstructorKeyword()
        is KtObjectDeclaration -> nameIdentifier ?: getObjectKeyword()
        is KtNamedDeclaration -> nameIdentifier
        else -> null
    } ?: this

    private fun String.capitalized() = replaceFirstChar { it.uppercase() }

    private companion object {
        const val SPLIT_WHY = "Why: properties and `init` blocks run from top to bottom, so a reader must see them together."
        const val ORDER_WHY = "Why: a class reads from its state through its entry points to its details, " +
            "so a reader misses a member that is out of this order."
        const val REGION_HINT = ", or wrap it and the function it helps in `// region <Name>` and `// endregion`"
    }
}
