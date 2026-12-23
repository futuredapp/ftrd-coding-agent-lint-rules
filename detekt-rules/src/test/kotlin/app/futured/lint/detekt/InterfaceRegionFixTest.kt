package app.futured.lint.detekt

import app.futured.lint.detekt.layout.withoutClasspath
import dev.detekt.api.Rule
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.kotlin.config.LanguageVersionSettingsImpl
import org.junit.jupiter.api.Test
import kotlin.random.Random

/**
 * Follows the printed fixes of [InterfaceImplementationRegion] in random classes, word for word, until it has no finding.
 * Where [ClassMemberOrder] had no finding before, it must have none after any of them.
 */
class InterfaceRegionFixTest {

    @Test
    fun `following the printed fixes leaves no finding, adds none to ClassMemberOrder and loses no member`() {
        val originals = Random(SEED).let { random -> List(CLASSES) { RandomImplementation(random).lines() } }
        val classes = originals.map { FixedImplementation(it) }
        val leftovers = mutableListOf<String>()
        var clean = findings(ClassMemberOrder(), classes).let { found -> classes.indices.filter { it !in found }.toSet() }
        assertThat(clean.size).describedAs("classes to compare with ClassMemberOrder").isGreaterThan(CLASSES / 10)
        val kinds = mutableSetOf<String>()

        var isDone = false
        repeat(MAX_ROUNDS) {
            if (isDone) return@repeat
            val found = findings(InterfaceImplementationRegion(), classes)
            isDone = found.isEmpty()
            val others = findings(ClassMemberOrder(), classes)
            clean.filter { it in others && !classes[it].hid(others.getValue(it).first()) }.forEach { index ->
                leftovers +=
                    "ClassMemberOrder, after ${classes[index].lastFix}\n${classes[index]}\n${others.getValue(index).first().message}"
            }
            clean = clean.filter { it !in others }.toSet()
            classes.forEachIndexed { index, klass ->
                val left = found[index].orEmpty()
                if (left.count { it.identity == klass.lastIdentity } >= klass.lastCount || (klass.hadOneFinding && left.isNotEmpty())) {
                    leftovers += "after ${klass.lastFix}\n$klass\n${left.first().message}"
                }
                klass.hadOneFinding = left.size == 1
                left.firstOrNull()?.let { next ->
                    kinds += next.signature.substringAfter('$').substringBefore(' ')
                    klass.lastCount = left.count { it.identity == next.identity }
                    runCatching { klass.apply(next) }.onFailure { throw AssertionError("${next.message}\n$klass", it) }
                }
            }
        }

        assertThat(leftovers.take(SHOWN)).describedAs("${leftovers.size} in all").isEmpty()
        assertThat(findings(InterfaceImplementationRegion(), classes).map { (index, left) -> "${classes[index]}\n${left.first().message}" })
            .isEmpty()
        assertThat(
            kinds,
        ).contains("missing", "label", "name", "nested", "repeated", "second", "group", "owner", "foreign", "deep", "order", "region")
        originals.zip(classes).forEach { (before, after) ->
            val members = before.filterNot { it.startsWith("//") }
            assertThat(after.members).containsExactlyInAnyOrderElementsOf(members)
            assertThat(after.members.filter { it.startsWith("val ") }).isEqualTo(members.filter { it.startsWith("val ") })
        }
    }

    private fun findings(rule: Rule, classes: List<FixedImplementation>): Map<Int, List<PrintedFinding>> {
        val code = "${INTERFACES.trimIndent()}\n" +
            classes.withIndex().joinToString("\n") { (index, klass) -> "abstract class K$index : Base(), One, Two, Three {\n$klass\n}" }
        val starts = code.lines().withIndex().filter { it.value.startsWith("abstract class K") }.map { it.index }
        return withoutClasspath(code) { file -> rule.visitFile(file, LanguageVersionSettingsImpl.DEFAULT) }
            .map { finding ->
                val line = finding.entity.location.source.line - 1
                val index = starts.indexOfLast { it <= line }
                index to PrintedFinding(finding.entity.signature, finding.message, line - starts[index] - 1)
            }
            .groupBy({ it.first }, { it.second })
    }

    private companion object {
        const val SEED = 48
        const val CLASSES = 600
        const val MAX_ROUNDS = 20
        const val SHOWN = 6
        const val INTERFACES = """
            abstract class Base { open fun onBase() = Unit }
            interface One { fun onA(); fun onB(); fun onC() }
            interface Two { fun onC(); fun onD(); fun onE() }
            interface Three { fun onF() }
        """
    }
}

/** A finding at [line] of a class body. */
private class PrintedFinding(
    val signature: String,
    val message: String,
    val line: Int,
) {
    /** Without the number that tells two equal ones apart. */
    val identity = signature.substringBefore(" #")
}

/**
 * Random members, one on a line. Most classes have their sections in order, so that [ClassMemberOrder] is silent about many of them,
 * and the overrides stand anywhere, alone or in regions with right and wrong names.
 */
private class RandomImplementation(
    private val random: Random,
) {
    private val overrides = listOf("onA", "onB", "onC", "onD", "onE", "onF").shuffled(random).toMutableList()
    private var number = 0

    fun lines(): List<String> {
        val sections = listOf(
            some(2) { "val v${number++} = 1" },
            some(2) { "fun ${name()}(p: P${number++}) = 1" } +
                if (random.nextInt(5) == 0) listOf("override fun onBase() = Unit") else emptyList(),
            some(1) { "internal fun sync${number++}() = 1" },
            some(2) { "private fun help${number++}() = 1" },
            some(1) { "class T${number++} { }" },
        ).map { it.toMutableList() }
        val chunks = (if (random.nextInt(5) == 0) sections.shuffled(random) else sections).flatMap { maybeRegion(it) }.toMutableList()
        repeat(random.nextInt(1, 5)) { chunks.add(random.nextInt(chunks.size + 1), implementation()) }
        return chunks.flatten()
    }

    private fun name() = listOf("load", "load", "save$number").random(random)

    private fun some(max: Int, member: () -> String) = List(random.nextInt(max + 1)) { member() }

    private fun maybeRegion(section: List<String>): List<List<String>> = when {
        section.isEmpty() -> emptyList()
        random.nextInt(4) == 0 -> listOf(region("Work${random.nextInt(2)}", section))
        else -> section.map { listOf(it) }
    }

    private fun implementation(): List<String> = when (random.nextInt(4)) {
        0 -> listOf(override())
        else -> region(regionName(), List(random.nextInt(1, 4)) { element(depth = 0) }.flatten())
    }

    private fun element(depth: Int): List<String> = when (random.nextInt(12)) {
        0 -> listOf("private fun help${number++}() = 1")
        1 -> listOf("fun ${name()}(p: P${number++}) = 1")
        2 -> if (random.nextBoolean()) listOf("internal fun sync${number++}() = 1") else listOf("val v${number++} = 1")
        3, 4 -> if (depth < 2) region(regionName(), List(random.nextInt(1, 3)) { element(depth + 1) }.flatten()) else listOf(override())
        5, 6 -> listOf(override(), "private fun help${number++}() = 1")
        else -> listOf(override())
    }

    private fun regionName() = listOf("One", "One", "Two", "Two", "Three", "Work", "Save").random(random)

    private fun region(name: String, content: List<String>) = listOf("// region $name") + content + "// endregion"

    private fun override(): String =
        overrides.removeFirstOrNull()?.let { "override fun $it() = Unit" } ?: "private fun help${number++}() = 1"
}

/** A class body that does what a fix says, in the words of the fix. */
private class FixedImplementation(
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
    private var lastMoved: List<Line> = emptyList()

    var hadOneFinding = false
    var lastIdentity: String? = null
        private set

    /** How many findings with this identity there were before the fix. */
    var lastCount = 1
    var lastFix: String? = null
        private set

    /** [ClassMemberOrder] judges what a region holds by its name, so a new name can show a problem that was there before. */
    fun hid(problem: PrintedFinding): Boolean = lastFix.orEmpty().let { fix ->
        fix.startsWith("name the region after") ||
            (fix.startsWith("write ") && ", a private function, starts the region" in problem.message)
    }

    val members: List<String> get() = lines.map { it.text }.filterNot { it.startsWith("//") }

    override fun toString() = lines.joinToString("\n") { it.text }

    fun apply(finding: PrintedFinding) {
        val fix = finding.message.substringAfter("Fix: ").removeSuffix(".")
        lastIdentity = finding.identity
        lastFix = "$fix, in\n$this\n"
        // Every name means what it does before the fix, so all of them are read first.
        val emptied = DELETE.find(fix)?.let { match -> namesIn(match.groupValues[1]).flatMap { regionsNamed(it) } }.orEmpty()
        // The region that a fix calls "the region" or "the inner one".
        var subject = regions().find { it.start == lines[finding.line] }
        val steps = fix.replace(DELETE, "").split(Regex(", and (?=move |put )| and (?=move )")).map { step -> read(step, subject) }
        steps.forEach { step -> subject = step(subject) }
        // Two regions can start at the same function. Only one that is empty now can be meant.
        emptied.filter { region -> linesOf(region).all { it.text.startsWith("//") } }.forEach { lines -= setOf(it.start, it.end) }
    }

    /** Reads one step, and returns what does it. The result of that is the region that the next step means with "it". */
    private fun read(step: String, subject: Markers?): (Markers?) -> Markers? {
        val sorted = SORT.matchEntire(step)?.let { regionNamed(it.groupValues[1]) }
        val newName = NEW_NAME.matchEntire(step)?.let { it.groupValues[1] } ?: "Feature".takeIf { step.startsWith("name the region after") }
        val around = MARKERS_AROUND.matchEntire(step)
        val leaving = LEAVING.matchEntire(step)
        return when {
            sorted != null -> { _ -> sorted.also { sort(it) } }
            newName != null -> { region -> rename(checkNotNull(region), newName) }
            around != null -> readMarkers(around)
            step == "delete the markers of the inner one" || DELETE_MARKERS.matches(step) -> { region -> region.also { dissolve(it) } }
            leaving != null -> readLeaving(leaving)
            else -> readMove(checkNotNull(MOVE.matchEntire(step)) { step }, subject)
        }
    }

    private fun dissolve(region: Markers?) {
        lines -= checkNotNull(region).let { setOf(it.start, it.end) }
    }

    private fun readMarkers(match: MatchResult): (Markers?) -> Markers? {
        val (name, first, last) = match.destructured
        val from = memberNamed(first)
        val to = if (last == "it") from else memberNamed(last)
        return { _ -> wrap(name, lines.subList(lines.indexOf(from), lines.indexOf(to) + 1).toList()) }
    }

    private fun readLeaving(match: MatchResult): (Markers?) -> Markers? {
        val (what, from) = match.destructured
        val region = regionNamed(from)
        val moving = namesIn(what).map { memberNamed(it) }
        return { moved ->
            val isBelow = lines.indexOf(lastMoved.first()) > lines.indexOf(region.start)
            lines -= moving.toSet()
            lines.addAll(if (isBelow) lines.indexOf(lastMoved.last()) + 1 else lines.indexOf(lastMoved.first()), moving)
            moved
        }
    }

    private fun readMove(match: MatchResult, subject: Markers?): (Markers?) -> Markers? {
        val (what, without, newRegion, into, to) = match.destructured
        val staying = namesIn(without).map { memberNamed(it) }.toSet()
        val isPronoun = what == "the region" || what == "that region"
        // "that region" is the one that the step before moved functions into.
        val named = if (isPronoun) null else what
        val moving: (Markers?) -> List<Line> = when {
            named == null -> { region -> linesOf(region ?: checkNotNull(subject)) - staying }
            named.startsWith("the region ") -> regionNamed(named).let { region -> { _ -> linesOf(region) - staying } }
            else -> namesIn(named).map { memberNamed(it) }.let { members -> { _ -> members } }
        }
        val target = if (into.isEmpty()) null else regionNamed(into)
        val place = readPlace(to)
        return { region ->
            val content = moving(region)
            lines -= content.toSet()
            val block = if (newRegion.isEmpty()) content else listOf(Line("// region $newRegion")) + content + Line("// endregion")
            lines.addAll(place(target), block)
            if (to == "in the order of the interface") sort(checkNotNull(target))
            lastMoved = block
            target ?: region
        }
    }

    private fun readPlace(place: String): (Markers?) -> Int {
        val (side, name) = PLACE.matchEntire(place)?.destructured ?: return { target ->
            if (place == "to the top of the class") 0 else lines.indexOf(checkNotNull(target) { place }.end)
        }
        val next = if (name.startsWith("the region ")) {
            regionNamed(name).let {
                if (side ==
                    "below"
                ) {
                    it.end
                } else {
                    it.start
                }
            }
        } else {
            memberNamed(name)
        }
        return { _ -> lines.indexOf(next) + if (side == "below") 1 else 0 }
    }

    /** The names of the interfaces are in the order of the alphabet. Groups and leading helpers stay where they are. */
    private fun sort(region: Markers) {
        val inner = regions().filter { it.start != region.start && it.start in linesOf(region) }.flatMap { linesOf(it) }.toSet()
        val direct = linesOf(region).drop(1).dropLast(1).filter { it !in inner }
        val operations = mutableListOf<MutableList<Line>>()
        direct.forEach { line ->
            if ("private fun" in
                line.text
            ) {
                operations.lastOrNull()?.add(line)
            } else if ("fun " in line.text) {
                operations += mutableListOf(line)
            }
        }
        val overrides = operations.filter { "override" in it.first().text }
        val index = lines.indexOf(region.end)
        val sorted = overrides.sortedBy { it.first().text }.flatten()
        lines.addAll(index, sorted.map { Line(it.text) })
        lines -= sorted.toSet()
    }

    private fun wrap(name: String, content: List<Line>): Markers? {
        val region = Markers(Line("// region $name"), Line("// endregion"))
        lines.add(lines.indexOf(content.first()), region.start)
        lines.add(lines.indexOf(content.last()) + 1, region.end)
        return region
    }

    private fun rename(region: Markers, name: String): Markers {
        val start = Line("// region $name")
        lines[lines.indexOf(region.start)] = start
        return Markers(start, region.end)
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

    /** Of a region and the one around it that start at the same function, the outer one. */
    private fun regionNamed(name: String): Markers = regionsNamed(name).last()

    private fun regionsNamed(name: String): List<Markers> {
        val (label, first) = checkNotNull(REGION.matchEntire(name)) { name }.destructured
        val twins = regions().filter { it.start.text == "// region $label" }
        if (first.isEmpty()) return listOf(twins.single())
        val start = memberNamed(first)
        return twins.filter { region ->
            linesOf(region).let { inside ->
                inside.find { "fun " in it.text }
                    ?: inside.find { !it.text.startsWith("//") }
            } ==
                start
        }
    }

    private fun namesIn(names: String): List<String> = NAME.findAll(names).map { it.value }.toList()

    private fun memberNamed(name: String): Line {
        val label = name.trim('`').substringBefore('(')
        val type = name.substringAfter('(', "").substringBefore(')')
        return lines.single { line ->
            !line.text.startsWith("//") &&
                Regex("""\b$label\b.*""" + if (type.isEmpty()) "" else """: $type\).*""").containsMatchIn(line.text)
        }
    }

    private companion object {
        const val REGION_NAME = "the region `[^`]+`(?: that starts with `[^`]+`)?"
        const val MEMBERS = "(?:`[^`]+`(?:, | and )?)+"
        val REGION = Regex("the region `([^`]+)`(?: that starts with (`[^`]+`))?")
        val NAME = Regex("$REGION_NAME|`[^`]+`")
        val DELETE = Regex(", and delete (the region .+), which (?:is|are) then empty")
        val DELETE_MARKERS = Regex("delete the markers of ($REGION_NAME)")
        val SORT = Regex("put the functions of ($REGION_NAME) in the order of the interface")
        val MARKERS_AROUND = Regex("put `// region (\\w+)` above (`[^`]+`) and `// endregion` below (it|`[^`]+`)")
        val NEW_NAME = Regex("write `// region (\\w+)`")
        val LEAVING = Regex("move ($MEMBERS) out of ($REGION_NAME), to the other side of .+")
        val PLACE = Regex("directly (above|below) ($REGION_NAME|`[^`]+`)")
        val MOVE = Regex(
            "move ($REGION_NAME|the region|that region|$MEMBERS)(?: without ($MEMBERS))?(?: out of (?:$REGION_NAME))?" +
                "(?: into a new `// region (\\w+)`)?(?: (?:into|to the end of) ($REGION_NAME))?,? ?(.*)",
        )
    }
}
