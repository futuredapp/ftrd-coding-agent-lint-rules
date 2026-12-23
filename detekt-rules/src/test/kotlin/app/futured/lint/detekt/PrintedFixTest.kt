package app.futured.lint.detekt

import app.futured.lint.detekt.layout.withoutClasspath
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.kotlin.config.LanguageVersionSettingsImpl
import org.junit.jupiter.api.Test
import kotlin.random.Random

/**
 * Follows the printed fixes in random classes, word for word, until the rule has no finding.
 * So a fix that leaves its own finding, empties a region, or changes the order of the properties fails here.
 */
class PrintedFixTest {

    @Test
    fun `following the printed fixes leaves no finding, loses no member and keeps the order of the properties`() {
        val originals = Random(SEED).let { random -> List(CLASSES) { RandomClass(random).lines() } }
        val classes = originals.map { FixedClass(it) }

        val leftovers = mutableListOf<String>()

        repeat(MAX_ROUNDS) { round ->
            findings(classes).forEach { (index, found) ->
                val klass = classes[index]
                assertThat(
                    found.map {
                        it.message
                    },
                ).describedAs("after ${klass.lastFix}\n$klass").noneMatch { "holds no declaration" in it }
                assertThat(
                    found.map {
                        it.signature
                    },
                ).describedAs("round $round, after ${klass.lastFix}\n$klass").doesNotContain(klass.lastSignature)
                if (klass.hadOneFinding &&
                    !isInterfaceRegionLeftBehind(klass, found.first())
                ) {
                    leftovers +=
                        "after ${klass.lastFix}\n$klass\n${found.first().message}"
                }
                klass.hadOneFinding = found.size == 1
                runCatching { klass.apply(found.first()) }.onFailure { throw AssertionError("${found.first().message}\n$klass", it) }
            }
        }

        assertThat(leftovers).isEmpty()
        assertThat(findings(classes).map { (index, found) -> "${classes[index]}\n${found.first().message}" }).isEmpty()
        originals.zip(classes).forEach { (before, after) ->
            val members = before.filterNot { it.startsWith("//") }
            assertThat(after.members).containsExactlyInAnyOrderElementsOf(members)
            assertThat(after.members.filter { it.isInitialization() }).isEqualTo(members.filter { it.isInitialization() })
        }
    }

    /**
     * The one case where a fix may lead to a new finding: the last public function leaves a region with an interface region in it.
     * The outer region then has the place of the interface. `InterfaceImplementationRegion` asks to move the inner one out.
     */
    private fun isInterfaceRegionLeftBehind(klass: FixedClass, found: Found) =
        " directly " in klass.lastFix.orEmpty().lines().first() && found.message.startsWith("The region ") &&
            ", the implementation of an interface, stands above " in found.message

    private fun findings(classes: List<FixedClass>): Map<Int, List<Found>> {
        val code =
            "$INTERFACES\n" + classes.withIndex().joinToString("\n") { (index, klass) -> "class K$index : Actions, Other {\n$klass\n}" }
        val starts = code.lines().withIndex().filter { it.value.startsWith("class K") }.map { it.index }
        return withoutClasspath(code) { file -> ClassMemberOrder().visitFile(file, LanguageVersionSettingsImpl.DEFAULT) }
            .map { finding ->
                val line = finding.entity.location.source.line - 1
                val index = starts.indexOfLast { it <= line }
                index to Found(finding.entity.signature, finding.message, line - starts[index] - 1)
            }
            .groupBy({ it.first }, { it.second })
    }

    private companion object {
        const val SEED = 46
        const val CLASSES = 300
        const val MAX_ROUNDS = 20
        const val INTERFACES = "interface Actions { fun onA(); fun onB() }\ninterface Other { fun onC(); fun onD() }"
    }
}

/** A finding at [line] of a class body. */
private class Found(
    val signature: String,
    val message: String,
    val line: Int,
)

private fun String.isInitialization() = startsWith("val ") || startsWith("init ")

/** Random members, one on a line, in regions up to two deep, with names that repeat so that there are overloads and equal regions. */
private class RandomClass(
    private val random: Random,
) {
    private val lines = mutableListOf<String>()
    private val overrides = mutableListOf("onA", "onB", "onC", "onD")
    private val single = mutableListOf("constructor(p: P0)", "constructor(p: Q0)", "companion object { }")
    private var number = 0

    fun lines(): List<String> {
        repeat(random.nextInt(2, 7)) { if (random.nextInt(3) == 0) region() else member() }
        return lines
    }

    /** A region inside [outer] has another name. Two that start at the same function could not be told apart. */
    private fun region(outer: String? = null) {
        val name = (listOf("Work", "Work", "Save", "Actions", "Other") - setOfNotNull(outer)).random(random)
        lines += "// region $name"
        repeat(random.nextInt(1, 5)) { if (outer == null && random.nextInt(4) == 0) region(name) else member() }
        lines += "// endregion"
    }

    private fun member() {
        val id = number++
        val function = "fun ${listOf("load", "find", "help$id", "save$id").random(random)}(p: P$id) = 1"
        lines += when (random.nextInt(12)) {
            0 -> "val v$id = 1"
            1 -> if (random.nextBoolean()) "init { }" else "val v$id = 1"
            2 -> "class T$id { }"
            3 -> single.removeRandom() ?: "class T$id { }"
            4, 5 -> overrides.removeRandom()?.let { "override fun $it() = Unit" } ?: function
            6 -> "internal $function"
            7, 8 -> "private $function"
            else -> function
        }
    }

    private fun MutableList<String>.removeRandom(): String? = if (isEmpty()) null else removeAt(random.nextInt(size))
}

/** A class body that does what a fix says, in the words of the fix. */
private class FixedClass(
    code: List<String>,
) {
    /** Compared by identity, because two markers can have the same text. */
    private class Line(
        val text: String,
    )

    private class Markers(
        val start: Line,
        val end: Line,
    )

    private val lines = code.map { Line(it) }.toMutableList()

    var hadOneFinding = false
    var lastSignature: String? = null
        private set
    var lastFix: String? = null
        private set

    val members: List<String> get() = lines.map { it.text }.filterNot { it.startsWith("//") }

    override fun toString() = lines.joinToString("\n") { it.text }

    fun apply(found: Found) {
        val fix = found.message.substringAfter("Fix: ").removeSuffix(".").substringBefore(". Or move ")
            .substringBefore(", or put it below").replace(", and keep the properties and `init` blocks in their order", "")
        // Moving the properties up joins them, but the member above them can also be out of place for another reason.
        lastSignature = found.signature.takeUnless { LATE in fix }
        lastFix = "$fix, in\n$this\n"
        val emptied = DELETE.find(fix)?.let { match -> NAME.findAll(match.groupValues[1]).map { regionNamed(it.value) }.toList() }.orEmpty()
        val whole = fix.replace(DELETE, "").removePrefix("move ")
        // Overloads that part: one goes to the others, one to its section.
        val leaving = generateSequence(LEAVING.find(whole)) { LEAVING.find(whole.substring(0, it.range.first)) }.toList()
        val move = (
            leaving.lastOrNull()?.let {
                whole.substring(0, it.range.first)
            } ?: whole
            ).removeSuffix(OWN_REGION).replace(", directly ", ", ")
        val stray = STRAY.matchEntire(move)
        val target = TARGET.matchEntire(move)
        when {
            LATE in move -> moveInitialization(move)
            stray != null -> stray.destructured.let { (what, from, side, to) ->
                put(namedIn(what, regionNamed(from)), side, edgeOf(to, side))
            }
            target != null -> moveTo(target)
            else -> error(found.message)
        }
        leaving.asReversed().map {
            it.destructured
        }.forEach { (what, side, to) -> put(NAME.findAll(what).toList().map { memberNamed(it.value) }, side, edgeOf(to, side)) }
        emptied.forEach { lines -= setOf(it.start, it.end) }
    }

    private fun moveTo(match: MatchResult) {
        val (what, side, to, strays, straySide) = match.destructured
        val leaving = if (strays.isEmpty()) emptyList() else namedIn(strays, regionNamed(to))
        val leavingEdge = if (strays.isEmpty()) null else edgeOf(match.groupValues.last(), straySide)
        put(moved(what), side, edgeOf(to, side))
        leavingEdge?.let { put(leaving, straySide, it) }
    }

    /** The line to go [side] of, where a region counts with its markers. */
    private fun edgeOf(name: String, side: String): Line {
        if (!name.startsWith("the region ")) return memberNamed(name)
        return regionNamed(name).let { if (side == "below") it.end else it.start }
    }

    /** The lines of each thing in the list [what], in the order of the list. A region can say what it goes without. */
    private fun moved(what: String): List<Line> = ITEM.findAll(what).toList().flatMap { match ->
        val name = match.groupValues[1]
        val without = match.groupValues[2] + match.groupValues[3]
        when {
            without.isNotEmpty() -> partOf(regionNamed(name), without)
            name.startsWith("the region ") -> linesOf(regionNamed(name))
            else -> listOf(memberNamed(name))
        }
    }

    private fun partOf(region: Markers, without: String): List<Line> {
        val inside = linesOf(region)
        val (nested, members) = NAME.findAll(without).map { it.value }.partition { it.startsWith("the region ") }
        val staying = nested.flatMap { linesOf(regionNamed(it)) } + namedIn(members.joinToString(), region)
        // A region inside goes with what it holds.
        val markers = regions().filter { it.start in inside && it != region }
            .filter { linesOf(it).drop(1).dropLast(1).all { line -> line in staying } }
        return inside - staying.toSet() - markers.flatMap { listOf(it.start, it.end) }.toSet()
    }

    private fun put(what: List<Line>, side: String, next: Line) {
        lines -= what.toSet()
        lines.addAll(lines.indexOf(next) + if (side == "below") 1 else 0, what)
    }

    /** The late properties and `init` blocks are always the last ones, and the fix says how many. */
    private fun moveInitialization(fix: String) {
        val count = Regex("^the (\\d+) properties").find(fix)?.groupValues?.get(1)?.toInt() ?: 1
        val late = lines.filter { it.text.isInitialization() }.takeLast(count)
        lines -= late.toSet()
        lines.addAll(if (TO_TOP in fix) 0 else lines.indexOfLast { it.text.isInitialization() } + 1, late)
    }

    private fun linesOf(region: Markers) = lines.subList(lines.indexOf(region.start), lines.indexOf(region.end) + 1).toList()

    /** Every region after the ones inside it. */
    private fun regions(): List<Markers> {
        val open = ArrayDeque<Line>()
        return lines.mapNotNull { line ->
            if (line.text.startsWith("// region")) open.addLast(line)
            if (line.text == "// endregion") Markers(open.removeLast(), line) else null
        }
    }

    private fun regionNamed(name: String): Markers {
        val (label, first) = checkNotNull(REGION.matchEntire(name)) { name }.destructured
        val twins = regions().filter { it.start.text == "// region $label" }
        return if (first.isEmpty()) twins.single() else twins.first { startOf(it).let { start -> start in linesNamed(first) } }
    }

    private fun startOf(region: Markers) = linesOf(region).filterNot { it.text.startsWith("//") }.let { inside ->
        inside.find { "fun " in it.text } ?: inside.find { it.text != "init { }" } ?: inside.firstOrNull()
    }

    /** Every `init` block has the same name. */
    private fun linesNamed(name: String) = if (name ==
        "the `init` block"
    ) {
        lines.filter { it.text == "init { }" }
    } else {
        listOf(memberNamed(name))
    }

    private fun namedIn(names: String, region: Markers): List<Line> {
        val initializers = linesOf(region).filter { it.text == "init { }" }.toMutableList()
        return NAME.findAll(names).map { if (it.value == "the `init` block") initializers.removeAt(0) else memberNamed(it.value) }.toList()
    }

    private fun memberNamed(name: String): Line = when (name) {
        "the final `init` block" -> lines.last { it.text == "init { }" }
        "the `init` block" -> lines.first { it.text == "init { }" }
        "the companion object" -> lines.single { it.text.startsWith("companion") }
        "the secondary constructor" -> lines.single { it.text.startsWith("constructor") }
        else -> {
            val label = name.trim('`').substringBefore('(')
            val type = name.substringAfter('(', "").substringBefore(')')
            lines.single { line -> Regex("""\b$label\b.*""" + if (type.isEmpty()) "" else """: $type\).*""").containsMatchIn(line.text) }
        }
    }

    private companion object {
        const val MEMBER = "the final `init` block|the `init` block|the companion object|the secondary constructor|`[^`]+`"
        const val REGION_NAME = "the region `[^`]+`(?: that starts with (?:$MEMBER))?"
        const val LATE = "which keeps the order of the initialization"
        const val OWN_REGION = ", or into a region of its own"
        const val TO_TOP = "to the top of the class"
        val LEAVING =
            Regex(", and ((?:(?:$MEMBER)(?:, | and )?)+)(?: out of (?:$REGION_NAME),)? (?:directly )?(above|below) ($REGION_NAME|$MEMBER)$")
        val REGION = Regex("the region `([^`]+)`(?: that starts with ($MEMBER))?")
        val NAME = Regex("the region `[^`]+`(?: that starts with (?:$MEMBER))?|$MEMBER")
        val DELETE = Regex(", and delete (.+), which (?:is|are) then empty")
        val STRAY = Regex("(.+) out of (the region .+), (above|below) (.+)")
        val ITEM = Regex("($REGION_NAME|$MEMBER)(?: \\(without (.+?)\\)(?=, | and |$)| without (.+)$)?")
        val TARGET = Regex("(.+?)(?: directly)? (above|below) (.+?)(?:, and (.+) out of that region, (above|below) (.+))?")
    }
}
