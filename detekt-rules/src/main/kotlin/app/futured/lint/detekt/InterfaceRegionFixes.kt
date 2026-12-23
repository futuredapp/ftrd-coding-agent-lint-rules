package app.futured.lint.detekt

import app.futured.lint.detekt.layout.DirectInterface
import app.futured.lint.detekt.layout.Region
import org.jetbrains.kotlin.psi.KtClassBody
import org.jetbrains.kotlin.psi.KtClassInitializer
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtSecondaryConstructor
import org.jetbrains.kotlin.psi.psiUtil.startOffsetSkippingComments

/** Writes the parts of an [InterfacePlan] as fixes: what moves and where it goes. */
internal class InterfaceRegionFixes(
    private val body: KtClassBody,
    private val groups: InterfaceGroups,
    private val plan: InterfacePlan,
    private val names: InterfaceRegionNames,
) {
    private val places by lazy(LazyThreadSafetyMode.NONE) { InterfaceRegionPlaces(body, groups, plan, names) }

    val outOfOrder: List<Home> get() = places.outOfOrder

    fun newRegion(contract: DirectInterface): Fix {
        val regionName = groups.nameOf(contract)
        val overrides = groups.contracts.overridesOf(contract)
        if (places.canWrap(contract)) {
            val end = if (overrides.size == 1) "it" else names.shown(overrides.last())
            return Fix("put `// region $regionName` above ${names.shown(overrides.first())} and `// endregion` below $end")
        }
        val moving = plan.contentFor(contract)
        val place = places.placeOf(contract)
        return Fix("move ${names.shown(moving)} into a new `// region $regionName`, $place", departuresOf(moving + place.leaving))
    }

    /** Moves [overrides] into the region of their interface, each to its place in the order of that interface. */
    fun moveInto(home: Home, overrides: List<KtNamedFunction>): Fix {
        val content = plan.sequenceOf(home.region)
        val moving = content.sequence.filter { it.region == null && it.key in overrides }
        // Those that end up next to each other move together.
        val runs = mutableListOf<MutableList<Block>>()
        moving.forEach { block ->
            val run = runs.lastOrNull()?.takeIf { content.sequence.indexOf(it.last()) == content.sequence.indexOf(block) - 1 }
            if (run == null) runs += mutableListOf(block) else run += block
        }
        val text = runs.joinToString(", and ") { run ->
            "move ${names.shown(run.flatMap { it.functions })} ${placeInto(home.region, content, run)}"
        }
        val relocation = relocationFor(home)
        return Fix(text + relocation.text, departuresOf(moving.flatMap { it.functions }) + relocation.departures)
    }

    fun moveGroup(region: Region, home: Home): Fix {
        val content = plan.sequenceOf(home.region)
        val block = content.sequence.first { it.region == region }
        val relocation = relocationFor(home)
        return Fix("move ${names.shown(region)} ${placeInto(home.region, content, listOf(block))}${relocation.text}", relocation.departures)
    }

    /** Puts a [block] that breaks the order of the interface to its place in the same region. */
    fun reorder(block: Block, content: BlockSequence): Fix {
        val shown = block.region?.let { names.shown(it) + without(it) } ?: names.shown(block.functions)
        return Fix("move $shown ${placeBetween(content, listOf(block))}")
    }

    /** What to do with a [region] that gets another name. [shown] is how the text calls it. */
    fun relocation(region: Region, shown: String = "the region"): Fix {
        if (region !in places.movable) return Fix("")
        if (places.staysInPlace(region)) {
            val beside = places.placesBeside(region)
            val text = beside.joinToString("") { (members, place) -> ", and move ${names.shown(members)} out of $shown, $place" }
            return Fix(text, departuresOf(beside.flatMap { it.first }))
        }
        val place = places.placeOf(region, "it")
        return Fix(", and move $shown${without(region)} $place", staying(region) + departuresOf(place.leaving))
    }

    fun moveRegion(region: Region, from: Region? = null): Fix {
        val shown = names.shown(region)
        val helpers = plan.helpersLeftBy[region].orEmpty()
        val prefix = if (helpers.isEmpty()) "" else "move ${names.shown(helpers)} ${endOf(region)}, and "
        val out = if (from == null) " " else " out of ${names.shown(from)}, "
        val place = places.placeOf(region, shown)
        val inside = groups.functions.filter { it in region }.map { function -> Departure(function) { around -> region.start in around } }
        return Fix(
            "${prefix}move $shown${without(region)}$out$place",
            inside + departuresOf(helpers + place.leaving) + staying(region),
        )
    }

    fun moveOut(function: KtNamedFunction, region: Region): Fix {
        val place = places.placeOf(function)
        return Fix("move ${names.shown(function)} out of ${names.shown(region)}, $place", departuresOf(listOf(function) + place.leaving))
    }

    /** The same for an override that goes to no other region. It takes its helpers along. */
    fun moveLoose(function: KtNamedFunction, region: Region): Fix {
        val moving = plan.blockOf(function).functions
        val place = places.placeOf(function)
        return Fix("move ${names.shown(moving)} out of ${names.shown(region)}, $place", departuresOf(moving + place.leaving))
    }

    /** The end of a [fix]: which regions are empty after it, and which ones only after [all] fixes of the report. */
    fun deletion(fix: Fix, all: List<Departure>): String {
        val own = plan.emptiedBy(fix.departures)
        val together = plan.emptiedBy(all).filter { region ->
            region !in own && fix.departures.any { it.declaration in region && it.leaves(region) }
        }
        return (if (own.isEmpty()) "" else ", and delete ${shown(own)}, which ${if (own.size == 1) "is" else "are"} then empty") +
            if (together.isEmpty()) "" else ", and delete ${shown(together)} once ${if (together.size == 1) "it is" else "they are"} empty"
    }

    private fun shown(regions: List<Region>) = names.listed(regions.map { names.shown(it) })

    /** Overrides give a region of private helpers another place in the class. */
    private fun relocationFor(home: Home): Fix =
        if (home.holdsOverrides || home.isNested) Fix("") else relocation(home.region, "that region")

    private fun placeInto(region: Region, content: BlockSequence, run: List<Block>): String {
        val following = laterIn(content, run)
        val helper = plan.stayingIn(region).firstOrNull { it.isPrivate() }
        // Overrides go above private helpers, also when a group holds those.
        val hasOnlyHelpers = content.fixed.all { it.key == null }
        return when {
            hasOnlyHelpers && helper != null -> {
                val group = content.fixed.find { helper in it.functions }
                "into ${names.shown(region)}, directly above ${group?.region?.let { names.shown(it) } ?: names.shown(helper)}" +
                    names.before(shownKeys(following)) +
                    group?.let { leaving(it, shownKeys(content.upTo(run))) { member -> member.isInitialization() } }.orEmpty()
            }

            hasOnlyHelpers -> "into ${names.shown(region)}${names.before(shownKeys(following))}"

            content.sequence.drop(content.sequence.indexOf(run.first())).none { it in content.fixed } && !hasMoreBelow(region) ->
                "to the end of ${names.shown(region)}${names.before(shownKeys(following))}"

            else -> "into ${names.shown(region)}, ${placeBetween(content, run)}"
        }
    }

    /** Next to the block before it that stays, or else the one after it. */
    private fun placeBetween(content: BlockSequence, run: List<Block>): String {
        val before = content.sequence.take(content.sequence.indexOf(run.first()))
        val anchor = before.lastOrNull { it in content.fixed }
        if (anchor != null) {
            val others = before.drop(before.indexOf(anchor) + 1)
            return "directly below ${anchor.region?.let { names.shown(it) } ?: names.shown(anchor.functions.last())}" +
                names.after(shownEnds(others)) +
                leaving(anchor, shownEnds(listOf(run.last()) + laterIn(content, run))) { !it.isInitialization() }
        }
        val next = content.sequence.first { it in content.fixed }
        return "directly above ${next.region?.let { names.shown(it) } ?: names.shown(next.functions.first())}" +
            names.before(shownKeys(laterIn(content, run))) +
            leaving(next, shownKeys(listOf(run.first()) + before)) { it.isInitialization() }
    }

    /** The overrides down to the last one of [run]. */
    private fun BlockSequence.upTo(run: List<Block>) = sequence.take(sequence.indexOf(run.last()) + 1).filter { it.key != null }

    /** What has to leave the group [anchor], so that it does not stand between the group and the [moved] functions. */
    private fun leaving(anchor: Block, moved: List<String>, isInTheWay: (KtDeclaration) -> Boolean): String {
        val members = anchor.region?.let { group -> body.othersIn(group).filter { body.canLeave(it, group) } }.orEmpty()
            .filter { isInTheWay(it) && it !in places.leavers }
        if (members.isEmpty()) return ""
        return ", and move ${names.shown(
            members,
        )} out of ${names.shown(checkNotNull(anchor.region))}, to the other side of ${names.listed(moved)}"
    }

    private fun KtDeclaration.isInitialization() = this is KtProperty || this is KtClassInitializer || this is KtSecondaryConstructor

    private fun shownEnds(blocks: List<Block>) =
        blocks.map { block -> block.region?.let { names.shown(it) } ?: names.shown(block.functions.last()) }

    /** The others below [run] that go to the same place. */
    private fun laterIn(content: BlockSequence, run: List<Block>): List<Block> =
        content.sequence.drop(content.sequence.indexOf(run.last()) + 1).takeWhile { it !in content.fixed }

    private fun shownKeys(blocks: List<Block>) =
        blocks.map { block -> block.region?.let { names.shown(it) } ?: names.shown(block.functions.first()) }

    /** The place of private helpers in [region], which have no order. */
    private fun endOf(region: Region): String {
        val last = plan.sequenceOf(region).sequence.lastOrNull { it in plan.sequenceOf(region).fixed }
        // In a group that a type ends, because the helpers would stand below the type otherwise.
        val group = last?.region?.takeIf { group -> body.othersIn(group).all { it.isInitialization() } }
        return if (last == null || !hasMoreBelow(region)) {
            "to the end of ${names.shown(region)}"
        } else {
            "into ${names.shown(region)}, directly below ${group?.let { names.shown(it) } ?: names.shown(last.functions.last())}"
        }
    }

    /** Whether something else, such as a nested type, stands below the functions of [region]. */
    private fun hasMoreBelow(region: Region): Boolean {
        val last = groups.contentOf(region).last()
        return body.othersIn(region).any { it.startOffsetSkippingComments > last.startOffsetSkippingComments }
    }

    /** The properties and types in a region stay when it moves. */
    private fun without(region: Region): String =
        body.othersIn(region).let { if (it.isEmpty()) "" else " without ${names.shown(it)}" }

    private fun staying(region: Region): List<Departure> =
        body.othersIn(region).map { declaration -> Departure(declaration) { it == region || it.start in region } }

    private fun departuresOf(declarations: List<KtDeclaration>) = declarations.map { Departure(it) }
}

/** What to do about one problem. The regions that [departures] empty come later, because other fixes can help to empty them. */
internal class Fix(
    val text: String,
    val departures: List<Departure> = emptyList(),
)
