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

/** A finding before it has its signature. [element] is where a `@Suppress` works, [location] what the report points to. */
internal class InterfaceRegionProblem(
    val identity: String,
    val location: PsiElement,
    val element: KtElement,
    val message: String,
)

/** Writes the findings of one class. */
internal class InterfaceRegionProblems(
    private val klass: KtClassOrObject,
    private val body: KtClassBody,
    private val groups: InterfaceGroups,
) {
    private val names = InterfaceRegionNames(body, groups)
    private val places by lazy(LazyThreadSafetyMode.NONE) { InterfaceRegionPlaces(body, groups, names) }
    private val fixes by lazy(LazyThreadSafetyMode.NONE) { InterfaceRegionFixes(body, groups, names, places) }
    private val name = if (klass is KtObjectDeclaration && klass.isCompanion()) {
        "the companion object of `${klass.containingClassOrObject?.name}`"
    } else {
        "`${klass.name}`"
    }

    fun all(): List<InterfaceRegionProblem> {
        val homes = groups.homes.values
        return groups.contracts.interfaces.flatMap { overridesOutside(it) } +
            homes.filterNot { it.isNamed }.map { wrongLabel(it) } +
            groups.misnamed.map { (region, contract) -> misnamed(region, contract) } +
            groups.nested.filterKeys { it !in groups.duplicates }.map { (region, root) -> nested(region, root) } +
            groups.repeated.map { repeated(it) } +
            groups.duplicates.map { (region, home) -> duplicate(region, home) } +
            groups.strays.map { (region, home) -> stray(region, home) } +
            (homes.map { it.region } + groups.duplicates.keys).flatMap { foreignFunctions(it) } +
            homes.flatMap { deepGroups(it.region) + functionOrder(it) } +
            (if (homes.size > 1) places.outOfOrder.map { regionOrder(it) } else emptyList())
    }

    private fun overridesOutside(contract: DirectInterface): List<InterfaceRegionProblem> {
        val home = groups.homes[contract]
        val overrides = groups.contracts.overridesOf(contract)
        if (home == null) {
            val isUnclear = overrides.any { groups.isUnclear(it) } || groups.hasEmptyRegion(contract)
            val regionName = groups.nameOf(contract)
            return listOfNotNull(regionName?.takeIf { overrides.isNotEmpty() && !isUnclear }?.let { missing(contract, it, overrides) })
        }
        val handled = (groups.duplicates + groups.strays).filterValues { it == home }.keys + home.region
        return overrides
            .filter { function -> handled.none { function in groups.contentOf(it) } && !groups.isUnclear(function) }
            .map { misplaced(it, home) }
    }

    private fun missing(contract: DirectInterface, regionName: String, overrides: List<KtNamedFunction>): InterfaceRegionProblem {
        val verb = if (overrides.size == 1) "implements" else "implement"
        val message = "${names.shown(overrides)} $verb `$regionName` in $name outside a region of that interface. " +
            "Why: a reader finds the implementation of an interface by the name of its region. " +
            "Fix: ${fixes.markersAround(contract, regionName, overrides) ?: fixes.newRegion(contract, regionName, overrides)}."
        return problem("missing region for ${contract.qualifiedName}", overrides.first(), message)
    }

    private fun misplaced(function: KtNamedFunction, home: Home): InterfaceRegionProblem {
        val moving = groups.withHelpers(listOf(function)).single().functions
        val message = "${names.shown(function)} implements `${shownName(home)}` in $name, but stands outside its region. " +
            "Why: a reader who opens the region takes it for the whole implementation. " +
            "Fix: move ${names.shown(moving)} ${fixes.placeIn(home, function)}${fixes.deletion(moving)}${fixes.moveIfNeeded(home)}."
        return problem("owner ${function.label}", function, message)
    }

    private fun wrongLabel(home: Home): InterfaceRegionProblem {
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
        val message = "$what Fix: write `// region $regionName`$closing${fixes.relocation(region, places.rankOf(home.contract))}."
        return problem("label ${region.name} for ${home.contract.qualifiedName}", region, message)
    }

    private fun misnamed(region: Region, contract: DirectInterface): InterfaceRegionProblem {
        val band = groups.contentOf(region).filter { groups.isOwn(it) }.mapNotNull { groups.contracts.bandOf(it) }.minOrNull()
        val message = "The region `${region.name}` in $name holds none of the functions of that interface. " +
            "Why: a reader looks for the implementation of `${groups.nameOf(contract) ?: contract.label}` there. " +
            "Fix: name the region after what its functions do${band?.let { fixes.relocation(region, places.rankOf(it)) }.orEmpty()}."
        return problem("name of region", region, message)
    }

    private fun nested(region: Region, root: Region): InterfaceRegionProblem {
        val inside = groups.functions.filter { it in region }
        val lonely = groups.withHelpers(inside).flatMap { it.functions }.filter { it !in region }.distinct()
        val home = groups.homes.values.first { it.region == region }
        val helpers = if (lonely.isEmpty()) "" else "move ${names.shown(lonely)} to the end of ${names.shown(region)}, and "
        val place = places.placeOf(places.rankOf(home.contract), names.shown(region), region)
        val message = "The region `${region.name}` stands inside the region `${root.name}` in $name. " +
            "Why: the outer region hides which interfaces the class implements. " +
            "Fix: ${helpers}move ${names.shown(region)}${fixes.without(region)} out of ${names.shown(root)}, " +
            "$place${fixes.deletion(inside + lonely + place.leaving, region)}."
        return problem("nested region ${region.name}", region, message)
    }

    private fun repeated(region: Region): InterfaceRegionProblem {
        val message = "A region `${region.name}` stands inside another region of the same interface in $name. " +
            "Why: an interface has one region, and a group in it needs a name of its own. " +
            "Fix: delete the markers of the inner one${fixes.orderWithout(region)}."
        return problem("repeated region ${region.name}", region, message)
    }

    private fun duplicate(region: Region, home: Home): InterfaceRegionProblem {
        val message = "${names.shown(region).capitalized()} is one more region of that interface in $name. " +
            "Why: a reader who opens one of them takes it for the whole implementation. " +
            "Fix: ${fixes.merge(region, home)}."
        return problem("second region ${region.name}", region, message)
    }

    private fun stray(region: Region, home: Home): InterfaceRegionProblem {
        val inside = groups.contentOf(region)
        val operations = groups.operationsIn(region)
        val canBeGroup = region.nested.isEmpty() && body.othersIn(region).isEmpty() && !inside.first().isPrivate() &&
            groups.contracts.interfacesNamed(region.name).isEmpty() && groups.sorted(operations, home.contract) == operations
        val fix = if (canBeGroup) "move ${names.shown(region)} to the end of ${names.shown(home.region)}" else fixes.merge(region, home)
        val message =
            "The region `${region.name}` holds functions of `${shownName(home)}` in $name outside the region of that interface. " +
                "Why: a reader who opens that region takes it for the whole implementation. " +
                "Fix: $fix${if (canBeGroup) fixes.moveIfNeeded(home) else ""}."
        return problem("group ${region.name} outside ${home.contract.qualifiedName}", region, message)
    }

    private fun foreignFunctions(region: Region): List<InterfaceRegionProblem> =
        groups.contentOf(region).filter { groups.isOwn(it) }.mapNotNull { function ->
            val band = groups.contracts.bandOf(function) ?: return@mapNotNull null
            val place = places.placeOf(function, band)
            val deletion = fixes.deletion(listOf(function) + place.leaving)
            val message =
                "${names.shown(function)} stands in the region `${region.name}` in $name, but that interface does not declare it. " +
                    "Why: a reader takes it for a part of the implementation. " +
                    "Fix: move ${names.shown(function)} out of ${names.shown(region)}, $place$deletion."
            problem("foreign ${function.label}", function, message)
        }

    private fun deepGroups(region: Region): List<InterfaceRegionProblem> {
        fun below(group: Region): List<Region> = group.nested.flatMap { listOf(it) + below(it) }
        val named = groups.nested.keys + groups.repeated
        return region.nested.filter { it !in named }.flatMap { below(it) }.filter { it !in named }.map { group ->
            val message = "The region `${group.name}` is a group inside a group in the region `${region.name}` in $name. " +
                "Why: with one level a reader still sees which functions belong to the interface. " +
                "Fix: delete the markers of ${names.shown(group)}${fixes.orderWithout(group)}."
            problem("deep region ${group.name}", group, message)
        }
    }

    private fun functionOrder(home: Home): List<InterfaceRegionProblem> {
        fun levels(region: Region): List<Region> = listOf(region) + region.nested.filter { it !in groups.nested }.flatMap { levels(it) }
        return levels(home.region).flatMap { level ->
            val ranked = groups.operationsIn(level).filter { groups.rankOf(it.function, home.contract) != null }
            val sorted = fixes.inThisOrder(ranked, home)
            (ranked - sorted.toSet()).map { operation ->
                val message = "${names.shown(operation.function)} breaks the order of `${shownName(home)}` in $name. " +
                    "Why: a reader compares the implementation with the interface from top to bottom. " +
                    "Fix: move ${names.shown(operation.functions)} ${fixes.placeNextTo(operation.function, home, sorted)}."
                problem("order ${operation.function.label}", operation.function, message)
            }
        }
    }

    private fun regionOrder(home: Home): InterfaceRegionProblem {
        val place = places.placeOf(places.rankOf(home.contract), names.shown(home.region), home.region)
        val message = "The region `${home.region.name}` breaks the order of the interfaces in the header of $name. " +
            "Why: a reader who knows the header expects the regions in the same order. " +
            "Fix: move ${names.shown(home.region)}${fixes.without(home.region)} $place${fixes.deletion(place.leaving)}."
        return problem("region order ${home.region.name}", home.region, message)
    }

    private fun shownName(home: Home) = groups.nameOf(home.contract) ?: home.contract.label

    private fun problem(identity: String, function: KtNamedFunction, message: String) =
        InterfaceRegionProblem(identity, function.nameIdentifier ?: function, function, message)

    /** With its first function where another region can have the same name, now or later. */
    private fun problem(identity: String, region: Region, message: String): InterfaceRegionProblem {
        val first = groups.functions.find { it in region }
        val isUnique = identity.startsWith("label ")
        return InterfaceRegionProblem(
            if (isUnique) identity else "$identity ${first?.label.orEmpty()}".trim(),
            region.start,
            first ?: klass,
            message,
        )
    }

    private fun String.capitalized() = replaceFirstChar { it.uppercase() }
}
