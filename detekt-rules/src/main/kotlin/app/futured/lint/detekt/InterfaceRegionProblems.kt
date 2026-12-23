package app.futured.lint.detekt

import app.futured.lint.detekt.layout.DirectInterface
import app.futured.lint.detekt.layout.Region
import app.futured.lint.detekt.layout.label
import com.intellij.psi.PsiElement
import org.jetbrains.kotlin.psi.KtClassBody
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtObjectDeclaration
import org.jetbrains.kotlin.psi.psiUtil.containingClassOrObject

/** Writes the findings of one class. */
internal class InterfaceRegionProblems(
    private val klass: KtClassOrObject,
    private val body: KtClassBody,
    private val groups: InterfaceGroups,
) {
    private val names = InterfaceRegionNames(body, groups)
    private val plan = InterfacePlan(body, groups)
    private val fixes = InterfaceRegionFixes(body, groups, plan, names)
    private val name = if (klass is KtObjectDeclaration && klass.isCompanion()) {
        "the companion object of `${klass.containingClassOrObject?.name}`"
    } else {
        "`${klass.name}`"
    }

    fun all(): List<InterfaceRegionProblem> {
        val homes = groups.homes.values
        val drafts = plan.missing.map { missing(it) } +
            homes.flatMap { misplaced(it) } +
            homes.filterNot { it.isNamed }.map { wrongLabel(it) } +
            groups.misnamed.map { (region, contract) -> misnamed(region, contract) } +
            // A group inside a group loses its markers, and its name with them.
            groups.misnamedInside.filterKeys { it !in plan.deep }.map { (region, contract) -> misnamed(region, contract) } +
            groups.nested.filterKeys { it !in groups.duplicates }.map { (region, root) -> nested(region, root) } +
            groups.repeated.map { repeated(it) } +
            groups.duplicates.map { (region, home) -> duplicate(region, home) } +
            groups.strays.map { (region, home) -> stray(region, home) } +
            (homes.map { it.region } + groups.duplicates.keys).flatMap { foreignFunctions(it) + looseOverrides(it) } +
            plan.deep.map { (group, region) -> deepGroup(group, region) } +
            homes.flatMap { functionOrder(it) } +
            (if (homes.size > 1) fixes.outOfOrder.map { regionOrder(it) } else emptyList())
        val departures = drafts.flatMap { it.fix.departures }
        return drafts.map { draft ->
            val message = "${draft.reason} Fix: ${draft.fix.text}${fixes.deletion(draft.fix, departures)}."
            InterfaceRegionProblem(draft.identity, draft.location, draft.element, message)
        }
    }

    private fun missing(contract: DirectInterface): Draft {
        val overrides = groups.contracts.overridesOf(contract)
        val verb = if (overrides.size == 1) "implements" else "implement"
        val reason = "${names.shown(overrides)} $verb `${groups.nameOf(contract)}` in $name outside a region of that interface. " +
            "Why: a reader finds the implementation of an interface by the name of its region."
        return problem("missing region for ${contract.qualifiedName}", overrides.first(), reason, fixes.newRegion(contract))
    }

    /** The overrides outside the region of their interface, but for those that another region of it or a feature region holds. */
    private fun misplaced(home: Home): List<Draft> {
        val others = (groups.duplicates + groups.strays).filterValues { it == home }.keys.flatMap { groups.contentOf(it) }
        return (plan.incomingTo(home.contract) - others.toSet()).map { function ->
            val reason = "${names.shown(function)} implements `${shownName(home)}` in $name, but stands outside its region. " +
                "Why: a reader who opens the region takes it for the whole implementation."
            problem("owner ${function.label}", function, reason, fixes.moveInto(home, listOf(function)))
        }
    }

    private fun wrongLabel(home: Home): Draft {
        val region = home.region
        val regionName = checkNotNull(groups.nameOf(home.contract))
        val candidates = groups.contracts.interfacesNamed(region.name)
        val what = if (candidates.size > 1) {
            "The region `${region.name}` in $name fits ${names.listed(candidates.map { "`${it.qualifiedName}`" })}. " +
                "Why: a reader can't tell which of them it implements."
        } else {
            "The region `${region.name}` holds the implementation of `$regionName` in $name, but its name does not say so. " +
                "Why: a reader finds the implementation of an interface by the name of its region."
        }
        // The closing marker may repeat the name, and must then match.
        val closing = if (region.end.text.endsWith("endregion")) "" else " and `// endregion $regionName`"
        val relocation = fixes.relocation(region)
        val fix = Fix("write `// region $regionName`$closing${relocation.text}", relocation.departures)
        return problem("label ${region.name} for ${home.contract.qualifiedName}", region, what, fix)
    }

    private fun misnamed(region: Region, contract: DirectInterface): Draft {
        val reason = "The region `${region.name}` in $name holds none of the functions of that interface. " +
            "Why: a reader looks for the implementation of `${groups.nameOf(contract) ?: contract.label}` there."
        val relocation = if (region in groups.misnamedInside) Fix("") else fixes.relocation(region)
        return problem(
            "name of region",
            region,
            reason,
            Fix("name the region after what its functions do${relocation.text}", relocation.departures),
        )
    }

    private fun nested(region: Region, root: Region): Draft {
        val reason = "The region `${region.name}` stands inside the region `${root.name}` in $name. " +
            "Why: the outer region hides which interfaces the class implements."
        return problem("nested region ${region.name}", region, reason, fixes.moveRegion(region, from = root))
    }

    private fun repeated(region: Region): Draft {
        val reason = "A region `${region.name}` stands inside another region of the same interface in $name. " +
            "Why: an interface has one region, and a group in it needs a name of its own."
        return problem("repeated region ${region.name}", region, reason, Fix("delete the markers of the inner one"))
    }

    private fun duplicate(region: Region, home: Home): Draft {
        val reason = "${names.shown(region).capitalized()} is one more region of that interface in $name. " +
            "Why: a reader who opens one of them takes it for the whole implementation."
        return problem("second region ${region.name}", region, reason, fixes.moveInto(home, groups.contentOf(region)))
    }

    private fun stray(region: Region, home: Home): Draft {
        val fix = if (region in plan.movingGroups) fixes.moveGroup(region, home) else fixes.moveInto(home, groups.contentOf(region))
        val reason =
            "The region `${region.name}` holds functions of `${shownName(home)}` in $name outside the region of that interface. " +
                "Why: a reader who opens that region takes it for the whole implementation."
        return problem("group ${region.name} outside ${home.contract.qualifiedName}", region, reason, fix)
    }

    private fun foreignFunctions(region: Region): List<Draft> = groups.contentOf(region).filter { it in plan.foreign }.map { function ->
        val reason =
            "${names.shown(function)} stands in the region `${region.name}` in $name, but that interface does not declare it. " +
                "Why: a reader takes it for a part of the implementation."
        problem("foreign ${function.label}", function, reason, fixes.moveOut(function, region))
    }

    private fun looseOverrides(region: Region): List<Draft> = groups.contentOf(region).filter { it in plan.loose }.map { function ->
        val owner = checkNotNull(groups.ownerOf(function)).let { groups.nameOf(it) }
        val reason = "${names.shown(function)} implements `$owner` in $name, but stands in the region `${region.name}`. " +
            "Why: a reader takes it for a part of that implementation."
        problem("owner ${function.label}", function, reason, fixes.moveLoose(function, region))
    }

    private fun deepGroup(group: Region, region: Region): Draft {
        val reason = "The region `${group.name}` is a group inside a group in the region `${region.name}` in $name. " +
            "Why: with one level a reader still sees which functions belong to the interface."
        return problem("deep region ${group.name}", group, reason, Fix("delete the markers of ${names.shown(group)}"))
    }

    private fun functionOrder(home: Home): List<Draft> = plan.levelsOf(home).flatMap { level ->
        val content = plan.sequenceOf(level)
        val coming = plan.incomingTo(home.contract).toSet()
        content.sequence.filter { it !in content.fixed && it.key !in coming && it.region !in plan.movingGroups }.map { block ->
            val shown = block.region?.let { names.shown(it).capitalized() } ?: names.shown(block.functions.first())
            val reason = "$shown breaks the order of `${shownName(home)}` in $name. " +
                "Why: a reader compares the implementation with the interface from top to bottom."
            val fix = fixes.reorder(block, content)
            block.region?.let { problem("order of group ${it.name}", it, reason, fix) }
                ?: problem("order ${block.functions.first().label}", block.functions.first(), reason, fix)
        }
    }

    private fun regionOrder(home: Home): Draft {
        val reason = "The region `${home.region.name}` breaks the order of the interfaces in the header of $name. " +
            "Why: a reader who knows the header expects the regions in the same order."
        return problem("region order ${home.region.name}", home.region, reason, fixes.moveRegion(home.region))
    }

    private fun shownName(home: Home) = groups.nameOf(home.contract) ?: home.contract.label

    private fun problem(identity: String, function: KtNamedFunction, reason: String, fix: Fix) =
        Draft(identity, function.nameIdentifier ?: function, function, reason, fix)

    /** With its first function where another region can have the same name, now or later. */
    private fun problem(identity: String, region: Region, reason: String, fix: Fix): Draft {
        val first = groups.contentOf(region).firstOrNull() ?: groups.functions.find { it in region }
        val isUnique = identity.startsWith("label ")
        return Draft(
            if (isUnique) identity else "$identity ${first?.label.orEmpty()}".trim(),
            region.start,
            first ?: klass,
            reason,
            fix,
        )
    }

    private fun String.capitalized() = replaceFirstChar { it.uppercase() }

    /** A finding whose fix does not say yet which regions it empties. */
    private class Draft(
        val identity: String,
        val location: PsiElement,
        val element: KtElement,
        val reason: String,
        val fix: Fix,
    )
}

/** A finding before it has its signature. [element] is where a `@Suppress` works, [location] what the report points to. */
internal class InterfaceRegionProblem(
    val identity: String,
    val location: PsiElement,
    val element: KtElement,
    val message: String,
)
