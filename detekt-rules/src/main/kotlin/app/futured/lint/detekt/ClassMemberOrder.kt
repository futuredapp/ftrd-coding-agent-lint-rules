package app.futured.lint.detekt

import app.futured.lint.detekt.layout.ClassContracts
import app.futured.lint.detekt.layout.DirectInterface
import app.futured.lint.detekt.layout.FunctionBand
import app.futured.lint.detekt.layout.FunctionBlock
import app.futured.lint.detekt.layout.FunctionOrder
import app.futured.lint.detekt.layout.OverrideOwner
import app.futured.lint.detekt.layout.Region
import app.futured.lint.detekt.layout.RegionContentProblem
import app.futured.lint.detekt.layout.Regions
import app.futured.lint.detekt.layout.SeparatedOverload
import app.futured.lint.detekt.layout.SingleInterfaceUseCase
import app.futured.lint.detekt.layout.UseCaseContracts
import app.futured.lint.detekt.layout.callableName
import app.futured.lint.detekt.layout.contentProblems
import app.futured.lint.detekt.layout.label
import app.futured.lint.detekt.layout.parseRegions
import com.intellij.psi.PsiElement
import dev.detekt.api.Config
import dev.detekt.api.Configuration
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Location
import dev.detekt.api.Rule
import dev.detekt.api.config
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
 * The rule also reports malformed markers in a class body, and overloads of one section that do not stand together.
 * Overloads of another visibility each belong to the section of their visibility, so it compares those only when they follow each other.
 *
 * A property or `init` block below a function or a secondary constructor is late. The finding is at that property,
 * and the functions above it get none because of it. The fix moves it up, together with the late ones above it.
 * So their order never changes, and neither does what the class does, because they pass only functions, constructors and types.
 * A nested type above a property is the one that moves.
 *
 * An extension property that only computes, such as `val State.isActive get() = this is State.Saving`, stores nothing
 * and works like a function. It may stand anywhere, in a region too, and separates no overloads.
 * One with a delegate, and a computed property without a receiver, belong with the other properties.
 *
 * An override that only a superclass declares belongs to the functions of its visibility.
 * An override from an interface belongs in the region of that interface, and `InterfaceImplementationRegion` says so.
 * This rule checks only where an existing region stands against the other sections, and skips the overrides outside one.
 * All fixes of one report fit together, in any order: see [MemberPlan].
 * In rare classes, where several regions lose their first function or all they hold, a second run can still report something.
 * The exception is a class whose only interface is a use case contract, see [SingleInterfaceUseCase]: `execute` or `build`
 * is its first function. The contracts are set in `futured` › `useCaseContracts`, see [UseCaseContracts].
 *
 * The rule runs without type resolution too, in code that only iOS compiles, and checks everything that needs no types there.
 *
 * Five switches, all on by default, each turn one part of the order off. The rule then ignores what the part is about:
 * no finding asks to move it, and no message names that order. The markers and the content of regions are always checked.
 * - `checkInitialization`: properties, `init` blocks and secondary constructors at the top. Off, none of them is late, and they never move,
 *   so they stay where they are when a fix moves the region around them.
 * - `checkFunctionOrder`: sections 3 to 6. Off, functions and their regions have any order among themselves,
 *   but still stand between the properties and the types. A function of another visibility separates no overloads then.
 * - `checkTypePlacement`: sections 7 and 8. Off, a type stays in its region when a fix moves the region.
 * - `checkOverloads`: overloads stand together.
 * - `checkUseCaseEntryPoint`: `execute` or `build` is the first function. Off, it counts as an override outside a region.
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

    @Configuration("Properties, `init` blocks and secondary constructors stand at the top, with nothing else between them")
    private val checkInitialization: Boolean by config(true)

    @Configuration("Public functions stand first, then the regions of interfaces, internal and protected functions, and private ones")
    private val checkFunctionOrder: Boolean by config(true)

    @Configuration("Nested types and then the companion object stand at the end")
    private val checkTypePlacement: Boolean by config(true)

    @Configuration("Overloads stand together")
    private val checkOverloads: Boolean by config(true)

    @Configuration("`execute` or `build` is the first function of a use case")
    private val checkUseCaseEntryPoint: Boolean by config(true)

    private val checks by lazy(LazyThreadSafetyMode.NONE) {
        LayoutChecks(checkInitialization, checkFunctionOrder, checkTypePlacement, checkOverloads, checkUseCaseEntryPoint)
    }
    private val useCases by lazy(LazyThreadSafetyMode.NONE) { UseCaseContracts.from(config) }

    override fun visitKtFile(file: KtFile) {
        if (!file.isScript()) file.declarations.filterIsInstance<KtClassOrObject>().forEach { check(it) }
    }

    private fun check(klass: KtClassOrObject) {
        val body = klass.body ?: return
        val identities = mutableMapOf<String, Int>()
        ClassLayout(klass, body, useCases, checks).problems().sortedBy { it.location.textRange.startOffset }.forEach { problem ->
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

/** Whose functions an outermost region holds. */
private enum class GroupOwner { CLASS, INTERFACE, UNKNOWN }

/** Finds the problems in the [body] of one class. Nested types are only members here. */
private class ClassLayout(
    private val klass: KtClassOrObject,
    private val body: KtClassBody,
    useCases: UseCaseContracts,
    private val checks: LayoutChecks,
) {
    private val name = if (klass is KtObjectDeclaration && klass.isCompanion()) {
        "the companion object of `${klass.containingClassOrObject?.name}`"
    } else {
        "`${klass.name}`"
    }
    private val regions: Regions = parseRegions(body, ::isNoSeparator)
    private val contracts = ClassContracts.of(klass)
    private val functions = body.declarations.filterIsInstance<KtNamedFunction>()
    private val names = MemberNames(body.declarations, regions, ::bandOf)

    /** `execute` or `build` of a use case. A region for its interface, which it does not need, brings the general rule back. */
    private val useCaseFunction: KtNamedFunction? =
        SingleInterfaceUseCase.entryPoint(contracts, useCases)?.takeIf { interfacesOf(it).isEmpty() }
    private val entryPoint = useCaseFunction?.takeIf { checks.useCaseEntryPoint }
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

    private val arrangement: Arrangement
    private val moves: ClassMoves
    private val content: List<RegionContentProblem>
    private val separated: List<SeparatedOverload>
    private val fixes: MemberFixes
    private val initialization: Initialization

    init {
        content = order.regionProblems + interfaceGroups.flatMap { (region, inside) -> featureGroupProblems(region, inside) }
        val leadingHelpers = content.filter { it.kind == RegionContentProblem.Kind.STARTS_WITH_HELPER }.flatMap { it.functions }.toSet()
        arrangement = Arrangement(members(leadingHelpers))
        val overloads = Overloads(functions, order, checks, ::bandOf)
        moves = ClassMoves(arrangement, regions, overloads)
        separated = overloads.separatedIn(moves.blocksAfter)
        val lateEntryPoint = entryPoint.takeIf { !isEntryPointFirst }
        val unplaced = functions - arrangement.members.flatMap { it.functions }.toSet() - setOfNotNull(lateEntryPoint)
        val interfaceOverrides = unplaced.filter { it != useCaseFunction && contracts.ownerOf(it) is OverrideOwner.Interface }
        val ignored = body.declarations.filter { it.isExtensionGetter() || sectionOf(it)?.let(checks::ignores) == true }
        val plan = MemberPlan(moves, regions, checks, separated, content, unplaced, interfaceOverrides, ignored, overloads, lateEntryPoint)
        initialization = Initialization(arrangement)
        fixes = MemberFixes(names, regions, moves, plan)
    }

    fun problems(): List<LayoutProblem> =
        regions.problems.map { problem ->
            val message = problem.messageIn(name, helpersNeedRegion = checks.functionOrder)
            LayoutProblem("region marker ${problem.identity}", problem.marker, klass, message)
        } +
            listOfNotNull(entryPoint?.takeIf { !isEntryPointFirst }?.let { lateEntryPoint(it) }) +
            arrangement.late.map { lateState(it) } +
            moves.all.map { position(it) } +
            content.map { regionContent(it) } +
            separated.map { overload(it) }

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

    /** An extension getter may stand anywhere, and a property between two functions moves up. */
    private fun isNoSeparator(declaration: KtDeclaration): Boolean = declaration.isExtensionGetter() ||
        (checks.initialization && sectionOf(declaration) == Section.INITIALIZATION)

    private fun bandOf(function: KtNamedFunction): FunctionBand? = when (contracts.ownerOf(function)) {
        null, OverrideOwner.Superclass -> contracts.bandOf(function)
        else -> FunctionBand.PUBLIC.takeIf { function == entryPoint && isEntryPointFirst }
    }

    private fun members(leadingHelpers: Set<KtNamedFunction>): List<Member> {
        // One member for all entries, because they always stand together.
        val lastEntry = body.declarations.lastOrNull { it is KtEnumEntry }
        val others = body.declarations.mapNotNull { declaration ->
            sectionOf(declaration)?.takeIf { !checks.ignores(it) && (it != Section.ENUM_ENTRIES || declaration == lastEntry) }
                ?.let { Member(it, declaration) }
        }
        val implementations = interfaceGroups.map { (region, inside) ->
            Member(Section.INTERFACES, inside.first(), region, inside, leadingHelpers = leadingHelpers)
        }
        val blocks = order.blocks.map { block ->
            val kind = sectionOf(block)
            Member(checks.placeOf(kind), block.first, block.region, block.functions, block, leadingHelpers, kind)
        }
        return (others + implementations + blocks).sortedBy { it.offset }
    }

    /** Null for a function, whose section depends on its [FunctionBlock], and for an extension getter, which has none. */
    private fun sectionOf(declaration: KtDeclaration): Section? = when (declaration) {
        is KtProperty -> Section.INITIALIZATION.takeUnless { declaration.isExtensionGetter() }
        is KtClassInitializer -> Section.INITIALIZATION
        is KtSecondaryConstructor -> Section.CONSTRUCTORS
        is KtEnumEntry -> Section.ENUM_ENTRIES
        is KtObjectDeclaration -> if (declaration.isCompanion()) Section.COMPANION else Section.NESTED_TYPES
        is KtClassOrObject -> Section.NESTED_TYPES
        else -> null
    }

    private fun sectionOf(block: FunctionBlock): Section = when (block.band) {
        FunctionBand.PUBLIC -> if (entryPoint in block.functions) Section.ENTRY_POINT else Section.PUBLIC
        FunctionBand.INTERNAL_OR_PROTECTED -> Section.INTERNAL_OR_PROTECTED
        FunctionBand.PRIVATE -> Section.PRIVATE
    }

    private fun position(move: Move): LayoutProblem {
        val member = move.member
        val fix = fixes.fixOf(move)
        val message = if (move.isSplitting && initialization.isSplitBy(member)) {
            "${names.shown(member).capitalized()} splits the initialization of $name. $SPLIT_WHY " +
                "Fix: $fix, and keep the properties and `init` blocks in their order."
        } else {
            val side = if (move.isDown) "above" else "below"
            "${names.described(member).capitalized()} stands $side ${neighborOf(move)} in $name. ${checks.whyOrder} Fix: $fix."
        }
        return LayoutProblem(
            "position ${identityOf(member)}",
            member.region?.start ?: member.main.nameElement(),
            member.main,
            message + fixes.hintAfter(move),
        )
    }

    /** A property or `init` block below a function is the one that is wrong, however many functions stand above it. */
    private fun lateState(late: Member): LayoutProblem {
        val above = arrangement.members.filter { it.section in Section.CONSTRUCTORS..Section.PRIVATE }
            .flatMap { member -> member.stayingFunctions.ifEmpty { listOf(member.first) } }
            .filter { it.startOffsetSkippingComments < late.offset }.maxBy { it.startOffsetSkippingComments }
        val neighbor = names.shown(above) + if (above is KtNamedFunction) ", ${names.nounOf(above)}," else ""
        val what = if (names.isFinalInitializer(late.first)) names.shown(late.first, isLast = true) else names.described(late)
        val why = if (initialization.isSplitAt(late)) SPLIT_WHY else checks.whyOrder
        val message = "${what.capitalized()} stands below $neighbor in $name. $why Fix: ${fixes.raise(late)}."
        return LayoutProblem("position ${stateIdentityOf(late.first)}", late.first.nameElement(), late.first, message)
    }

    /** An `init` block has no name, so its number among those of the class tells it apart. No fix changes that number. */
    private fun stateIdentityOf(declaration: KtDeclaration): String {
        if (declaration is KtProperty) return declaration.callableName
        val number = body.declarations.filterIsInstance<KtClassInitializer>().indexOf(declaration) + 1
        return declaration.label + if (number > 1) " #$number" else ""
    }

    /** A region has its first function too, because another region can have the same name, now or later. */
    private fun identityOf(member: Member): String =
        member.region?.let { "region ${it.name} ${member.stayingFunctions.first().label}" } ?: member.main.label

    /** The member that shows what is wrong. For one between the functions of a region that is the function on its wrong side. */
    private fun neighborOf(move: Move): String {
        val around = move.around?.takeIf { it == move.anchor } ?: return names.described(move.anchor)
        val function = if (move.isDown) around.stayingFunctions.last() else around.stayingFunctions.first()
        return "${names.shown(function)}, ${names.nounOf(function)},"
    }

    private fun lateEntryPoint(function: KtNamedFunction): LayoutProblem {
        val message = "${names.shown(function)} is not the first function of the use case $name. " +
            "Why: it is the only way in, so a reader starts there and reads the helpers after it. " +
            "Fix: ${fixes.moveToTop(function, functions.first())}."
        return problem("position", function, message)
    }

    private fun regionContent(problem: RegionContentProblem): LayoutProblem {
        val function = names.shown(problem.function)
        val region = names.shown(problem.region)
        val noun = names.nounOf(problem.function)
        val message = when (problem.kind) {
            RegionContentProblem.Kind.STARTS_WITH_HELPER ->
                "$function, $noun, starts $region in $name. Why: a reader should meet the operation before its details. " +
                    "Fix: ${fixes.startWithOperation(problem)}."

            RegionContentProblem.Kind.OTHER_BAND ->
                "$function, $noun, is in $region of $name, which holds ${names.pluralNounOf(problem.anchor)}. " +
                    "${checks.whyOneSection} Fix: ${fixes.leaveRegion(problem.function, problem.region)}."
        }
        return problem("region content", problem.function, message)
    }

    private fun overload(problem: SeparatedOverload): LayoutProblem {
        val message = "${names.shown(problem.function)} is separated from its overload ${names.shown(problem.overload)} in $name. " +
            "Why: a reader who finds one overload takes it for the only one. " +
            "Fix: ${fixes.joinOverloads(problem)}."
        return problem("overload", problem.function, message)
    }

    private fun problem(kind: String, function: KtNamedFunction, message: String) =
        LayoutProblem("$kind ${function.label}", function.nameElement(), function, message)

    private fun KtDeclaration.nameElement(): PsiElement = when (this) {
        is KtSecondaryConstructor -> getConstructorKeyword()
        is KtObjectDeclaration -> nameIdentifier ?: getObjectKeyword()
        // Its first child can be the comment above it.
        is KtClassInitializer -> initKeyword
        is KtNamedDeclaration -> nameIdentifier
        else -> null
    } ?: this

    private fun String.capitalized() = replaceFirstChar { it.uppercase() }

    private companion object {
        const val SPLIT_WHY = "Why: properties and `init` blocks run from top to bottom, so a reader must see them together."
    }
}
