package app.futured.lint.detekt

import app.futured.lint.detekt.layout.ClassContracts
import app.futured.lint.detekt.layout.DirectInterface
import app.futured.lint.detekt.layout.FunctionBand
import app.futured.lint.detekt.layout.FunctionBlock
import app.futured.lint.detekt.layout.FunctionOrder
import app.futured.lint.detekt.layout.OverloadPlace
import app.futured.lint.detekt.layout.OverrideOwner
import app.futured.lint.detekt.layout.Region
import app.futured.lint.detekt.layout.RegionContentProblem
import app.futured.lint.detekt.layout.Regions
import app.futured.lint.detekt.layout.SeparatedOverload
import app.futured.lint.detekt.layout.SingleInterfaceUseCase
import app.futured.lint.detekt.layout.UseCaseContracts
import app.futured.lint.detekt.layout.callableName
import app.futured.lint.detekt.layout.contentProblems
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
 * A named region, `// region Name` to `// endregion`, may keep private helpers next to each of its operations.
 * It counts as one block, at the position of its first function, in the section of its most visible one.
 * It hides nothing else: a property, a nested type or a function of another section between its functions is still out of place.
 * A region inside a region can group features. The outer one keeps the place of all of them, and each starts with an operation.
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
 * - A less visible overload directly next to its more visible one, with no declaration and no region between them. They move together.
 * - Private helpers that a missing marker may have left outside their region. The marker is reported.
 * - A helper that starts the region of an interface. One that starts a region inside it is reported.
 * - The place of an interface region inside a region with public functions of the type, because the outer region is the unit.
 *   `InterfaceImplementationRegion` reports such a region and asks to move it out.
 * - Production source sets with a name like a test folder, such as `testFlight` or `iosTestFlightMain`.
 *   The shipped config skips them, because the name does not differ from the test folder of a flavor, such as `testDemo`.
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
            // Only malformed markers can still be equal. Without the number, a baseline entry for one would hide the other.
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

/**
 * One thing that has a place in the order: a property, a type and so on, or a [block] of functions, or the [region] of an interface.
 * [first] is its first declaration, [main] the one that stands for it.
 */
private class Member(
    val section: Section,
    val first: KtDeclaration,
    val region: Region? = null,
    val functions: List<KtNamedFunction> = emptyList(),
    val block: FunctionBlock? = null,
    /** Helpers at the start of the [region]. They have to move, so nothing is out of place because of them. */
    private val leadingHelpers: Set<KtNamedFunction> = emptySet(),
) {
    val main: KtDeclaration = block?.takeIf { region == null }?.main ?: first
    val declarations: List<KtDeclaration> = functions.ifEmpty { listOf(first) }

    /** The [functions] that decide where the region stands, and on which side of them another member of the region does. */
    val stayingFunctions = functions - leadingHelpers
    val offset = (stayingFunctions.firstOrNull() ?: first).startOffsetSkippingComments

    fun isBefore(other: Member) = offset < other.offset

    /** Whether this is a region, and [other] stands in it on the wrong side of a function. */
    fun misplaces(other: Member): Boolean =
        other.section != section && region?.misplaces(other.first, stayingFunctions, belongsBelow = other.section > section) == true
}

/** The members of a class by whether they stay. Those that [splitInitialization] stand above the last property or `init` block. */
private class Arrangement(
    val members: List<Member>,
) {
    val splitInitialization: List<Member>

    /** The members that a region [misplaces][Member.misplaces], each with that region. */
    val betweenFunctions: Map<Member, Member>
    val inPlace: List<Member>

    /** Those of [inPlace] that stand at the start of a region with functions. The region is the one to go next to, not they. */
    val constructorsInRegions: List<Member>

    init {
        val lastInitialization = members.lastOrNull { it.section == Section.INITIALIZATION }
        // Properties and init blocks stay, so everything else above the last one has to move.
        val (splitting, rest) = members
            .partition { it.section != Section.INITIALIZATION && lastInitialization != null && it.isBefore(lastInitialization) }
        splitInitialization = splitting
        betweenFunctions = rest.filter { it.section != Section.INITIALIZATION }
            .mapNotNull { member -> members.find { it.misplaces(member) }?.let { member to it } }
            .toMap()
        val free = rest - betweenFunctions.keys
        // A constructor at the start of a region moves alone, so nothing has to make room for it.
        val inRegions = free.filter {
            it.section == Section.CONSTRUCTORS &&
                members.any { other -> other.region?.contains(it.first) == true }
        }
        val ordered = inOrder(free - inRegions.toSet()) { it.section.ordinal }
        constructorsInRegions = inRegions.filter { constructor ->
            ordered.none { it.section > Section.CONSTRUCTORS && it.isBefore(constructor) }
        }
        inPlace = (ordered + constructorsInRegions).sortedBy { it.offset }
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
    val functionsAbove = member.functions.filter { it.startOffsetSkippingComments < anchor.offset }
}

/** The move of the late properties and `init` blocks. [isSmaller] than moving the functions that split the initialization. */
private class LateInitialization(
    val text: String,
    val isSmaller: Boolean,
)

/** How the messages call the members of one class with these [functions]. */
private class MemberNames(
    private val declarations: List<KtDeclaration>,
    private val regions: Regions,
    private val bandOf: (KtNamedFunction) -> FunctionBand?,
) {
    private val overloadedNames = declarations.filterIsInstance<KtNamedFunction>()
        .groupingBy { it.name }.eachCount().filterValues { it > 1 }.keys
    private val finalInitializer = declarations.filterIsInstance<KtClassInitializer>().takeIf { it.size > 1 }?.last()
    private val hasOneConstructor = declarations.count { it is KtSecondaryConstructor } == 1

    /** With its kind, `load()`, a public function, for example. */
    fun described(member: Member): String {
        val noun = when {
            member.region != null && member.section != Section.INTERFACES -> "a group of ${member.section.functions} functions"
            member.region == null && member.main is KtNamedFunction && member.section != Section.ENTRY_POINT -> nounOf(member.main)
            member.first is KtClassInitializer -> null
            else -> member.section.noun
        }
        return listOfNotNull(shown(member), noun).joinToString(", ") + if (noun != null) "," else ""
    }

    fun shown(member: Member): String = member.region?.let { shown(it) } ?: shown(member.main)

    fun shown(declaration: KtDeclaration, isLast: Boolean = false): String = when {
        // The parameter types only where the class has overloads, because the name alone is easier to read.
        declaration is KtNamedFunction ->
            if (declaration.name in overloadedNames) "`${declaration.label}`" else "`${declaration.callableName}()`"

        declaration is KtClassInitializer -> if (isLast) "the final `init` block" else "the `init` block"

        declaration is KtSecondaryConstructor -> if (hasOneConstructor) "the secondary constructor" else "`${declaration.label}`"

        declaration is KtObjectDeclaration && declaration.isCompanion() -> "the companion object"

        else -> "`${declaration.name}`"
    }

    fun shown(region: Region): String {
        val inside = declarations.filter { it in region }
        // Every `init` block but the final one has the same name, so it tells few regions apart.
        val start = inside.find { it is KtNamedFunction } ?: inside.find { it !is KtClassInitializer } ?: inside.firstOrNull()
        return (if (region.name.isEmpty()) "the region without a name" else "the region `${region.name}`") +
            if (start != null && regions.hasTwin(region)) " that starts with ${shown(start, isLast = start == finalInitializer)}" else ""
    }

    fun shown(declarations: List<KtDeclaration>): String = listed(declarations.map { shown(it) })

    fun listed(names: List<String>): String =
        if (names.size < 2) names.joinToString() else names.dropLast(1).joinToString() + " and " + names.last()

    /** What a region in a list leaves behind when it moves. The brackets tell it from the rest of the list. */
    fun without(others: List<KtDeclaration>) = if (others.isEmpty()) "" else " (without ${shown(others)})"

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

/** Writes how to fix a problem of one class: what has to move, where it goes, and which regions that empties. */
private class FixText(
    private val names: MemberNames,
    private val regions: Regions,
    private val order: FunctionOrder,
) {
    /** Null when only the properties and `init` blocks can move, see [lateInitialization]. */
    fun fixOf(move: Move, arrangement: Arrangement): String? {
        val (member, anchor) = move
        // A block of functions ends or starts with a less visible overload, which must not lose its neighbor.
        val next = if (move.isDown) anchor.declarations.last() else anchor.first
        val place = placeOf(member, arrangement)
        val region = anchor.region ?: regions.pathTo(anchor.first).firstOrNull { member.first !in it }
        return when {
            move.isInRegion -> fixInRegion(move, arrangement)

            place != null -> joinOverloads(member.functions, place, arrangement)

            region != null -> moveAround(region, move, arrangement)

            else ->
                "move ${movedPart(member, arrangement)} ${move.direction} ${names.shown(next, isLast = true)}" +
                    deletion(member, next) + hintFor(move)
        }
    }

    /** What to do about the regions that a move of [declarations] next to [next] empties. The [keeping] region moves with them. */
    fun deletion(declarations: List<KtDeclaration>, next: KtDeclaration? = null, keeping: Region? = null): String {
        val emptied = regions.emptiedBy(declarations, next, keeping)
        if (emptied.isEmpty()) return ""
        return ", and delete ${names.listed(emptied.map { names.shown(it) })}, which ${if (emptied.size == 1) "is" else "are"} then empty"
    }

    /**
     * The other way to join the initialization: move up the properties and `init` blocks below [member].
     * That is safe as long as they move together, because they pass functions and nested types only.
     * The constructors below them come along, because they belong above [member] too.
     */
    fun lateInitialization(member: Member, arrangement: Arrangement): LateInitialization {
        val (late, early) = arrangement.inPlace.filter { it.section == Section.INITIALIZATION }.partition { member.isBefore(it) }
        val first = names.shown(late.first())
        val what = if (late.size == 1) first else "the ${late.size} properties and `init` blocks from $first on, in their order,"
        val target = if (early.isEmpty()) "to the top of the class" else "up to the other properties"
        val constructors = arrangement.inPlace.filter { it.section == Section.CONSTRUCTORS && member.isBefore(it) }.map { it.first }
        val along = if (constructors.isEmpty()) {
            ""
        } else {
            ", and ${names.shown(constructors)} directly below ${names.shown(late.last().first, isLast = true)}"
        }
        return LateInitialization(
            "move $what $target, which keeps the order of the initialization$along" +
                deletion(late.map { it.first } + constructors, early.lastOrNull()?.first),
            isSmaller = late.size < arrangement.splitInitialization.size,
        )
    }

    /** Whether the member itself keeps its place, because its functions move inside it or the properties move instead. */
    fun staysInPlace(move: Move, arrangement: Arrangement): Boolean = move.isInRegion || fixOf(move, arrangement) == null

    /** The place of a [member] next to its overloads that are in their place. */
    fun placeOf(member: Member, arrangement: Arrangement): OverloadPlace? =
        member.block?.let { order.placeIn(arrangement.inPlace.mapNotNull { other -> other.block }, it) }

    /** Moves a [function] out of a region of public functions. The nested types at the end of the region it goes to make room. */
    fun leaveRegion(function: KtNamedFunction, region: Region, arrangement: Arrangement): String {
        val (place, below) = outside(function, arrangement)
        return "move ${names.shown(function)} out of ${names.shown(region)}, $place" +
            (if (below.isEmpty()) ", or into a region of its own" else "") + deletion(listOf(function) + below)
    }

    /** Above the whole region around [above], unless [function] is in it too. */
    fun moveToTop(function: KtNamedFunction, above: KtNamedFunction): String {
        val region = regions.pathTo(above).find { function !in it }
        return "move ${names.shown(function)} above ${region?.let { names.shown(it) } ?: names.shown(above)}" +
            deletion(listOf(function), above)
    }

    fun joinOverloads(moving: List<KtNamedFunction>, place: OverloadPlace, arrangement: Arrangement): String {
        val target = place.region?.let { names.shown(it) } ?: names.shown(place.overload)
        val leaving = place.leaving.map { it to outside(it, arrangement) }
        return "move ${names.shown(moving - place.leaving.toSet())} directly ${if (place.goesBelow) "below" else "above"} $target" +
            leaving.joinToString("") { (function, to) -> ", and ${names.shown(function)} ${to.first}" } +
            deletion(moving + leaving.flatMap { (_, to) -> to.second }, place.overload)
    }

    /**
     * The last property is in the region too, maybe in a smaller region there. A function from outside that one goes below it.
     * When the functions would go to two places, or below a region that holds more than properties, their order can change.
     * Then the result is null, and the property moves instead.
     * A smaller region above the property moves with its functions, because its name can say whose functions it holds.
     */
    private fun fixInRegion(move: Move, arrangement: Arrangement): String? {
        val anchor = move.anchor.first
        val inner = move.functionsAbove.map { function -> regions.pathTo(anchor).find { function !in it } }.distinct()
        val holdsMore = inner.first()?.let { region ->
            arrangement.members.any {
                it.section != Section.INITIALIZATION &&
                    (it.declarations + it.first).any { member -> member in region }
            }
        }
        if (inner.size > 1 || holdsMore == true) return null

        val initialization = arrangement.members.filter { it.section == Section.INITIALIZATION }.map { it.first }
        // In source order, so that a helper stays below its operation.
        val shown = move.functionsAbove.map { function ->
            val region = regions.pathTo(function).find { anchor !in it }
            region?.let { names.shown(it) + names.without(initialization.filter { property -> property in it }) } ?: names.shown(function)
        }
        return "move ${names.listed(shown.distinct())} below ${inner.single()?.let {
            names.shown(it)
        } ?: names.shown(anchor, isLast = true)}"
    }

    /**
     * The anchor stands in a [region] that does not hold the member. So the member goes to the side of the region where it belongs,
     * and what would then stand on its wrong side leaves the region.
     */
    private fun moveAround(region: Region, move: Move, arrangement: Arrangement): String? {
        val (member, anchor) = move
        val section =
            arrangement.members.filter { member -> member.stayingFunctions.any { it in region } }.maxOfOrNull { it.section }
                ?: anchor.section
        val belongsBelow = section <= member.section
        if (move.isSplitting && !belongsBelow) return null

        val side = if (belongsBelow) "below" else "above"
        val leaving = arrangement.inPlace
            .filter { it != member && it.region == null && it.first in region }
            .filter { if (belongsBelow) it.section > member.section else it.section < member.section }
            .map { it.first }
        val moved = movedPart(member, arrangement)
        val edge = if (belongsBelow) member.declarations.last() else member.first
        val next = if (member.region == null) names.shown(edge) else names.shown(member)
        return when {
            leaving.isEmpty() -> "move $moved $side ${names.shown(region)}${deletion(member)}${hintFor(move)}"
            else -> "move $moved $side ${names.shown(region)}, and ${names.shown(leaving)} out of that region, $side $next" +
                deletion(member.declarations + leaving, keeping = member.region)
        }
    }

    /** Where an internal or protected [function] goes, and the types that have to go below it. */
    private fun outside(function: KtNamedFunction, arrangement: Arrangement): Pair<String, List<KtDeclaration>> {
        val place = order.placeOutside(arrangement.inPlace.mapNotNull { it.block }, function)
        val above = arrangement.inPlace.lastOrNull {
            it.section <= Section.INTERNAL_OR_PROTECTED && (it.region != null || function !in it.functions)
        }
        val region = regions.pathTo(above?.first ?: function).firstOrNull()
        val below = arrangement.inPlace
            .filter { region != null && it.region == null && it.section > Section.INTERNAL_OR_PROTECTED && it.first in region }
            .map { it.first }
        return when {
            place != null -> "directly ${if (place.goesBelow) "below" else "above"} ${names.shown(place.overload)}" to emptyList()
            region == null -> "below ${names.shown(checkNotNull(above).declarations.last(), isLast = true)}" to emptyList()
            below.isEmpty() -> "below ${names.shown(region)}" to emptyList()
            else -> "below ${names.shown(
                region,
            )}, and ${names.shown(below)} out of ${names.shown(region)}, below ${names.shown(function)}" to
                below
        }
    }

    /** A region moves without its other members, because each of them has a place of its own. */
    private fun movedPart(member: Member, arrangement: Arrangement): String {
        val region = member.region ?: return names.shown(member.declarations)
        val others = arrangement.members.filter { it != member && it.first in region }.map { names.shown(it) }
        return names.shown(region) + if (others.isEmpty()) "" else " without ${names.listed(others)}"
    }

    private fun deletion(member: Member, next: KtDeclaration? = null) = deletion(member.declarations, next, member.region)

    /** A region allows a helper next to its operation, but not above a property. */
    private fun hintFor(move: Move): String {
        val isHelper = move.member.section == Section.PRIVATE && move.member.region == null
        val isAboveFunction = move.isDown && move.anchor.first is KtNamedFunction
        return if (isHelper && isAboveFunction && !move.isSplitting) REGION_HINT else ""
    }

    private companion object {
        const val REGION_HINT = ", or put it below the function it helps and wrap both in `// region <Name>` and `// endregion`"
    }
}

/** Whose functions an outermost region holds. */
private enum class GroupOwner { CLASS, INTERFACE, UNKNOWN }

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
    private val names = MemberNames(body.declarations, regions, ::bandOf)

    /** `execute` or `build` of a use case. A region for its interface, which it does not need, brings the general rule back. */
    private val entryPoint: KtNamedFunction? =
        SingleInterfaceUseCase.entryPoint(contracts, useCases)?.takeIf { interfacesOf(it).isEmpty() }
    private val isEntryPointFirst = entryPoint == functions.firstOrNull()

    /** The outermost regions that belong to an interface, with their functions. */
    private val interfaceGroups: Map<Region, List<KtNamedFunction>>
    private val order: FunctionOrder

    init {
        val groups = regions.roots.associateWith { region -> functions.filter { it in region } }
        val owners = groups.mapValues { (_, inside) -> ownerOf(inside) }
        interfaceGroups = groups.filterKeys { owners[it] == GroupOwner.INTERFACE }
        val ownFunctions = functions - groups.filterKeys { owners[it] != GroupOwner.CLASS }.values.flatten().toSet()
        order = FunctionOrder(ownFunctions, regions) { function ->
            bandOf(function).takeIf { it == FunctionBand.PRIVATE || interfacesOf(function).isEmpty() }
        }
    }

    private val fixes = FixText(names, regions, order)

    fun problems(): List<LayoutProblem> {
        val content = order.regionProblems + interfaceGroups.flatMap { (region, inside) -> featureGroupProblems(region, inside) }
        val leadingHelpers = content.filter { it.kind == RegionContentProblem.Kind.STARTS_WITH_HELPER }.flatMap { it.functions }.toSet()
        val arrangement = Arrangement(members(leadingHelpers))
        val moves = arrangement.outOfPlace.map { moveOf(it, arrangement) }

        return regions.problems.map { LayoutProblem("region marker ${it.identity}", it.marker, klass, it.messageIn(name)) } +
            listOfNotNull(entryPoint?.takeIf { !isEntryPointFirst }?.let { lateEntryPoint(it) }) +
            moves.map { position(it, arrangement) } +
            content.map { regionContent(it, arrangement) } +
            order.separatedOverloads(blocksAfter(moves, arrangement)).map { overload(it, arrangement) }
    }

    /**
     * The blocks in the order that the [moves] lead to. So overloads that a region separates are reported together with its position.
     * A function that goes to its overloads is not among them.
     */
    private fun blocksAfter(moves: List<Move>, arrangement: Arrangement): List<FunctionBlock> {
        val members = arrangement.inPlace.toMutableList()
        val (staying, moving) = moves.partition { fixes.staysInPlace(it, arrangement) }
        members += staying.map { it.member }
        members.sortBy { it.offset }
        val (down, up) = moving.filter { fixes.placeOf(it.member, arrangement) == null }.partition { it.isDown }
        up.forEach { members.add(members.indexOf(it.anchor).coerceAtLeast(0), it.member) }
        down.asReversed().forEach { move ->
            val region = regions.pathTo(move.anchor.first).firstOrNull { move.member.first !in it }
            members.add(members.indexOfLast { it == move.anchor || region?.contains(it.first) == true } + 1, move.member)
        }
        return members.mapNotNull { it.block }
    }

    /** A region in the region of an interface groups its overrides, whose order and owners belong to the interface rule. */
    private fun featureGroupProblems(region: Region, functions: List<KtNamedFunction>): List<RegionContentProblem> =
        region.nested.flatMap { group ->
            contentProblems(group, functions.filter { it in group }) { FunctionBand.PRIVATE.takeIf { band -> FunctionBand.of(it) == band } }
        }

    /** The interfaces that the outermost region around [function] with the name of one stands for. More than one is ambiguous. */
    private fun interfacesOf(function: KtNamedFunction): List<DirectInterface> =
        regions.pathTo(function).firstNotNullOfOrNull { region ->
            region.name.takeIf { it.isNotEmpty() }?.let { contracts.interfacesNamed(it) }?.ifEmpty { null }
        }.orEmpty()

    /** A region belongs to the earliest section in it, in any order: public functions, then an interface, then the rest. */
    private fun ownerOf(group: List<KtNamedFunction>): GroupOwner {
        val (own, inherited) = group.filterNot { it.hasModifier(KtTokens.PRIVATE_KEYWORD) }.partition { interfacesOf(it).isEmpty() }
        return when {
            inherited.isEmpty() || own.any { bandOf(it) == FunctionBand.PUBLIC } -> GroupOwner.CLASS
            inherited.any { interfacesOf(it).size > 1 } -> GroupOwner.UNKNOWN
            else -> GroupOwner.INTERFACE
        }
    }

    private fun bandOf(function: KtNamedFunction): FunctionBand? = when (contracts.ownerOf(function)) {
        null, OverrideOwner.Superclass -> contracts.bandOf(function)
        else -> FunctionBand.PUBLIC.takeIf { function == entryPoint && isEntryPointFirst }
    }

    private fun members(leadingHelpers: Set<KtNamedFunction>): List<Member> {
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
        val implementations = interfaceGroups.map { (region, inside) ->
            Member(Section.INTERFACES, inside.first(), region, inside, leadingHelpers = leadingHelpers)
        }
        val blocks = order.blocks.map { Member(sectionOf(it), it.first, it.region, it.functions, it, leadingHelpers) }
        return (others + implementations + blocks).sortedBy { it.offset }
    }

    private fun sectionOf(block: FunctionBlock): Section = when (block.band) {
        FunctionBand.PUBLIC -> if (entryPoint in block.functions) Section.ENTRY_POINT else Section.PUBLIC
        FunctionBand.INTERNAL_OR_PROTECTED -> Section.INTERNAL_OR_PROTECTED
        FunctionBand.PRIVATE -> Section.PRIVATE
    }

    private fun position(move: Move, arrangement: Arrangement): LayoutProblem {
        val member = move.member
        val fix = fixes.fixOf(move, arrangement)
        val lateInitialization = if (move.isSplitting) fixes.lateInitialization(member, arrangement) else null
        val subject = if (move.isInRegion) names.shown(member.first) else names.shown(member)
        val message = if (move.isSplitting && arrangement.inPlace.first().isBefore(member)) {
            "${subject.capitalized()} splits the initialization of $name. $SPLIT_WHY " +
                "Fix: ${fix?.let { "$it, and keep the properties and `init` blocks in their order" } ?: lateInitialization?.text}."
        } else {
            val described = if (move.isInRegion) "$subject, ${names.nounOf(member.first)}," else names.described(member)
            "${described.capitalized()} stands ${if (move.isDown) "above" else "below"} ${neighborOf(move)} in $name. $ORDER_WHY " +
                "Fix: ${fix ?: lateInitialization?.text}."
        }
        val hint = lateInitialization?.takeIf { fix != null && it.isSmaller }?.let { " Or ${it.text}." }.orEmpty()
        return LayoutProblem(
            "position ${identityOf(member)}",
            member.region?.start ?: member.main.nameElement(),
            member.main,
            message + hint,
        )
    }

    /** A region has its first function too, because another region can have the same name, now or later. */
    private fun identityOf(member: Member): String =
        member.region?.let { "region ${it.name} ${member.stayingFunctions.first().label}" } ?: member.main.label

    private fun moveOf(member: Member, arrangement: Arrangement): Move {
        val around = arrangement.betweenFunctions[member]
        val candidates = (arrangement.inPlace + listOfNotNull(around)).distinct().sortedBy {
            it.offset
        }
        val above = candidates.lastOrNull { it.section < member.section && (member.isBefore(it) || it == around) }
        return Move(
            member,
            anchor = above ?: candidates.first { it.section > member.section },
            isDown = above != null,
            around,
            isSplitting = member in arrangement.splitInitialization,
        )
    }

    /** The member that shows what is wrong. For one between the functions of a region that is the function on its wrong side. */
    private fun neighborOf(move: Move): String {
        val around = move.around?.takeIf { it == move.anchor } ?: return names.described(move.anchor)
        val function = if (move.isDown) around.stayingFunctions.last() else around.stayingFunctions.first()
        return "${names.shown(function)}, ${names.nounOf(function)},"
    }

    private fun lateEntryPoint(function: KtNamedFunction): LayoutProblem {
        val message = "${names.shown(function)} is not the first function of the use case $name. " +
            "Why: it is the only way in, so a reader starts there and reads the helpers after it. " +
            "Fix: ${fixes.moveToTop(function, above = functions.first())}."
        return problem("position", function, message)
    }

    private fun regionContent(problem: RegionContentProblem, arrangement: Arrangement): LayoutProblem {
        val function = names.shown(problem.function)
        val region = names.shown(problem.region)
        val noun = names.nounOf(problem.function)
        val message = when (problem.kind) {
            RegionContentProblem.Kind.STARTS_WITH_HELPER ->
                "$function, $noun, starts $region in $name. Why: a reader should meet the operation before its details. " +
                    "Fix: move ${names.shown(problem.functions)} below ${names.shown(problem.anchor)}" +
                    "${fixes.deletion(problem.functions, problem.anchor)}."

            RegionContentProblem.Kind.OTHER_BAND ->
                "$function, $noun, is in $region of $name, which holds ${names.pluralNounOf(problem.anchor)}. " +
                    "Why: a region counts as one block in the order of the class, so it can't hold two of its sections. " +
                    "Fix: ${fixes.leaveRegion(problem.function, problem.region, arrangement)}."
        }
        return problem("region content", problem.function, message)
    }

    private fun overload(problem: SeparatedOverload, arrangement: Arrangement): LayoutProblem {
        val message = "${names.shown(problem.function)} is separated from its overload ${names.shown(problem.overload)} in $name. " +
            "Why: a reader who finds one overload takes it for the only one. " +
            "Fix: ${fixes.joinOverloads(problem.moving, problem.place, arrangement)}."
        return problem("overload", problem.function, message)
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
    }
}
