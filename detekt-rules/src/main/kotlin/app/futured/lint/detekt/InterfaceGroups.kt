package app.futured.lint.detekt

import app.futured.lint.detekt.layout.ClassContracts
import app.futured.lint.detekt.layout.DirectInterface
import app.futured.lint.detekt.layout.FunctionBand
import app.futured.lint.detekt.layout.OverrideOwner
import app.futured.lint.detekt.layout.Region
import app.futured.lint.detekt.layout.RegionProblem
import app.futured.lint.detekt.layout.Regions
import com.intellij.psi.PsiComment
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtClassBody
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction

/** Decides for one class which region belongs to which of its interfaces, and what each region holds. */
internal class InterfaceGroups(
    private val body: KtClassBody,
    val contracts: ClassContracts,
    val regions: Regions,
    val switches: InterfaceRegionSwitches,
) {
    val functions = body.declarations.filterIsInstance<KtNamedFunction>()

    /** The regions that stand in a region with another name but belong to an interface, each with its outermost region. */
    val nested: Map<Region, Region>

    /** The regions that stand in a region of the same interface. */
    val repeated: List<Region>

    val homes: Map<DirectInterface, Home>

    /** The interfaces with overrides but no region that holds them. */
    val homeless: List<DirectInterface>

    /** More regions with the name of an interface that has a [Home], and overrides of it. */
    val duplicates: Map<Region, Home>

    /** Regions with another name that hold only the implementation of an interface that has a [Home] elsewhere. */
    val strays: Map<Region, Home>

    /** Regions with the name of an interface, and functions that stay there but no override of that interface. */
    val misnamed: Map<Region, DirectInterface>

    /** The same inside regions with another name, and groups in the region of one interface with the name of another one. */
    val misnamedInside: Map<Region, DirectInterface>

    init {
        val inner = regions.roots.flatMap { root -> root.nested.flatMap { namedRegions(it, listOf(root)) } }
        repeated = inner.filter { it.isRepeated }.map { it.region }
        nested = inner.filterNot { it.isRepeated }.associate { it.region to it.root }

        homes = contracts.interfaces.mapNotNull { contract -> homeOf(contract)?.let { contract to it } }.toMap()
        homeless = contracts.interfaces.filter { contract ->
            val overrides = contracts.overridesOf(contract)
            homes[contract] == null && nameOf(contract) != null && overrides.isNotEmpty() &&
                overrides.none { isUnclear(it) } && !hasEmptyRegion(contract)
        }
        val homeRegions = homes.values.map { it.region }.toSet()
        duplicates = (regions.roots + nested.keys).filter { it !in homeRegions }.mapNotNull { region ->
            homes[contracts.interfaceNamed(region.name)]?.takeIf { holdsOverridesOf(region, it.contract) }?.let { region to it }
        }.toMap()
        strays = regions.roots.filter { it !in homeRegions && it !in duplicates }.mapNotNull { region ->
            homes[onlyOwnerIn(region)]?.let { region to it }
        }.toMap()
        misnamed = regions.roots.mapNotNull { region -> misnamedContract(region)?.let { region to it } }.toMap()
        // The functions of the class leave the regions of interfaces, so nothing is left to give those a name for.
        val certain = homeRegions + duplicates.keys
        misnamedInside = regions.roots.filter { it !in certain }.flatMap { inside(it, certain) }
            .mapNotNull { region -> misnamedContract(region)?.let { region to it } }.toMap() +
            homes.values.flatMap { home ->
                inside(home.region, certain).mapNotNull { group -> misnamedGroup(group, home)?.let { group to it } }
            }
    }

    /** The interface that [function] implements. Null when it is no override, or a superclass or an unknown type declares it. */
    fun ownerOf(function: KtNamedFunction): DirectInterface? = (contracts.ownerOf(function) as? OverrideOwner.Interface)?.contract

    /** Whether no interface declares this function, and it is no private helper either. */
    fun isOwn(function: KtNamedFunction): Boolean =
        !function.isPrivate() && contracts.ownerOf(function).let { it == null || it == OverrideOwner.Superclass }

    /** Whether [function] is an override that needs no region, because its interface has none and the class does not have to add one. */
    fun isLoose(function: KtNamedFunction): Boolean = !switches.requireRegions && ownerOf(function) in homeless

    /** Whether a marker is missing or has no name, so that nobody knows which region holds [function]. */
    fun isUnclear(function: KtNamedFunction): Boolean {
        val path = regions.pathTo(function)
        val isNamedAfterInterface = path.any { contracts.interfacesNamed(it.name).isNotEmpty() }
        return path.any { it.name.isEmpty() } || (regions.isExtentUnknownAt(function) && !isNamedAfterInterface)
    }

    /** Whether an empty region already has the name of [contract]. The other rule reports it, and says to move it around its functions. */
    fun hasEmptyRegion(contract: DirectInterface): Boolean = regions.problems.any { it.kind == RegionProblem.Kind.EMPTY } &&
        regions.roots.any { region -> contracts.interfaceNamed(region.name) == contract && body.declarations.none { it in region } }

    /** Whether a region that is not empty has the name of an interface, wherever it stands. */
    fun hasRegionNamedAfterInterface(): Boolean =
        body.declarations.any { declaration -> regions.pathTo(declaration).any { contracts.interfacesNamed(it.name).isNotEmpty() } }

    /** The functions in [region], without those in the region of another interface inside it. */
    fun contentOf(region: Region): List<KtNamedFunction> {
        val others = nested.keys.filter { it != region && it.start in region }
        return functions.filter { function -> function in region && others.none { function in it } }
    }

    /** The shortest name that fits only this interface. Null when there is none. */
    fun nameOf(contract: DirectInterface): String? =
        listOfNotNull(contract.label, contract.qualifiedName).find { contracts.interfaceNamed(it) == contract }

    /**
     * [region] and the regions in it that have the name of an interface.
     * Each holds an override of that interface that no smaller one of them holds.
     */
    private fun namedRegions(region: Region, around: List<Region>): List<NamedRegion> {
        val smaller = region.nested.flatMap { namedRegions(it, around + region) }
        val content = functions.filter { function -> function in region && smaller.none { !it.isRepeated && function in it.region } }
        val contract = contracts.interfaceNamed(region.name)?.takeIf { content.haveOverrideOf(it) } ?: return smaller
        val isRepeated = around.any { contracts.interfaceNamed(it.name) == contract }
        return listOf(NamedRegion(region, around.first(), isRepeated)) + smaller
    }

    private fun holdsOverridesOf(region: Region, contract: DirectInterface): Boolean = contentOf(region).haveOverrideOf(contract)

    /** An override with an unknown owner may be one of this interface. */
    private fun List<KtNamedFunction>.haveOverrideOf(contract: DirectInterface): Boolean =
        any { ownerOf(it) == contract || contracts.ownerOf(it) == OverrideOwner.Unknown }

    private fun homeOf(contract: DirectInterface): Home? {
        val named = regions.roots.filter { contracts.interfaceNamed(it.name) == contract }
        val nestedHome = nested.keys.find { contracts.interfaceNamed(it.name) == contract }
        return named.find {
            holdsOverridesOf(it, contract)
        }?.let { Home(contract, it, isNamed = true, isNested = false, holdsOverrides = true) }
            ?: nestedHome?.let { Home(contract, it, isNamed = true, isNested = true, holdsOverrides = true) }
            ?: named.find { region -> contentOf(region).let { inside -> inside.isNotEmpty() && inside.all { it.isPrivate() } } }
                ?.let { Home(contract, it, isNamed = true, isNested = false, holdsOverrides = false) }
            ?: regions.roots.find { mayGetNameOfInterface(it) && (onlyOwnerIn(it) == contract || ambiguousOwnerIn(it) == contract) }
                ?.takeIf { nameOf(contract) != null }
                ?.let { Home(contract, it, isNamed = false, isNested = false, holdsOverrides = true) }
    }

    /** A region with a feature name is fine where interfaces need no region. One with the name of an interface has to be right. */
    private fun mayGetNameOfInterface(region: Region): Boolean =
        switches.requireRegions || contracts.interfacesNamed(region.name).isNotEmpty()

    /** The interface that declares every function in [region] but the private helpers, although the region has another name. */
    private fun onlyOwnerIn(region: Region): DirectInterface? {
        val operations = contentOf(region).filterNot { it.isPrivate() }
        val owner = operations.firstOrNull()?.let { ownerOf(it) }
        return owner?.takeIf { operations.all { ownerOf(it) == owner && !isUnclear(it) } && contracts.interfaceNamed(region.name) != owner }
    }

    /** The interface that a name for several ones most likely means. */
    private fun ambiguousOwnerIn(region: Region): DirectInterface? {
        val candidates = contracts.interfacesNamed(region.name)
        if (candidates.size < 2 || candidates.any { it.qualifiedName == null }) return null
        return contentOf(region).firstNotNullOfOrNull { ownerOf(it) }?.takeIf { it in candidates }
    }

    private fun misnamedContract(region: Region): DirectInterface? =
        misleadingName(region)?.takeIf { contentOf(region).any { isOwn(it) || isLoose(it) } }

    /** Only what the interface of [home] declares stays in the [group], so without that nothing is left to give a name to. */
    private fun misnamedGroup(group: Region, home: Home): DirectInterface? =
        misleadingName(group)?.takeIf { it != home.contract && contentOf(group).any { function -> ownerOf(function) == home.contract } }

    private fun misleadingName(region: Region): DirectInterface? = contracts.interfaceNamed(region.name)
        ?.takeIf { contract -> homes[contract]?.region != region && !holdsOverridesOf(region, contract) }

    /** The regions at any depth in [region], but not those in [without]. */
    private fun inside(region: Region, without: Set<Region>): List<Region> =
        region.nested.filter { it !in without }.flatMap { listOf(it) + inside(it, without) }

    private class NamedRegion(
        val region: Region,
        val root: Region,
        val isRepeated: Boolean,
    )
}

/** What the config of [InterfaceImplementationRegion] switches on. */
internal class InterfaceRegionSwitches(
    val requireRegions: Boolean,
    val checkFunctionOrder: Boolean,
    val checkRegionOrder: Boolean,
)

/** The region that holds the implementation of [contract]. Every other function of that interface belongs in it. */
internal class Home(
    val contract: DirectInterface,
    val region: Region,
    /** False when the region has another name, so that it first needs the right one. */
    val isNamed: Boolean,
    /** Whether it stands in another region and not directly in the class body. */
    val isNested: Boolean,
    /** False when it holds only private helpers yet. */
    val holdsOverrides: Boolean,
)

internal fun KtNamedFunction.isPrivate(): Boolean = hasModifier(KtTokens.PRIVATE_KEYWORD)

/** The band of a function that has a place of its own. Null for one that belongs to an interface, or may do so. */
internal fun InterfaceGroups.ownBandOf(function: KtNamedFunction): FunctionBand? = when {
    function.isPrivate() -> FunctionBand.PRIVATE
    isOwn(function) -> contracts.bandOf(function)
    else -> null
}

internal operator fun Region.contains(marker: PsiComment): Boolean =
    marker.textRange.startOffset > start.textRange.startOffset && marker.textRange.startOffset < end.textRange.startOffset

/** The declarations in [region] that are no functions. They have a place of their own, so they stay when the region moves. */
internal fun KtClassBody.othersIn(region: Region): List<KtDeclaration> =
    declarations.filter { it !is KtNamedFunction && it in region }
