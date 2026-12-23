package app.futured.lint.detekt

import app.futured.lint.detekt.layout.withoutClasspath
import dev.detekt.api.Rule
import dev.detekt.test.TestConfig
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.kotlin.config.LanguageVersionSettingsImpl
import org.junit.jupiter.api.Test
import kotlin.random.Random

/**
 * Follows the printed fixes of [InterfaceImplementationRegion] in random classes, word for word: one after the other until it has
 * no finding, and all of one report at once.
 * Where [ClassMemberOrder] had no finding before, it must have none after them.
 */
class InterfaceRegionFixTest {

    @Test
    fun `following the printed fixes leaves no finding, adds none to ClassMemberOrder and loses no member`() {
        val kinds = followOneByOne(InterfaceImplementationRegion(), CLASSES)

        assertThat(
            kinds,
        ).contains("missing", "label", "name", "nested", "repeated", "second", "group", "owner", "foreign", "deep", "order", "region")
    }

    @Test
    fun `all fixes of one report fit together, whatever the order somebody applies them in`() {
        followAtOnce(InterfaceImplementationRegion(), CLASSES)
    }

    /** The kind `region` is the order of the regions, and `order` the one of the functions. */
    @Test
    fun `the fixes work with each switch off, alone and together, and none comes from a switch that is off`() {
        val kindOf = mapOf("requireRegions" to "missing", "checkFunctionOrder" to "order", "checkRegionOrder" to "region")
        val always = listOf("label", "name", "nested", "repeated", "second", "group", "owner", "foreign", "deep")

        SWITCHES_OFF.forEach { off ->
            val rule = { InterfaceImplementationRegion(TestConfig(*off.map { it to false }.toTypedArray())) }
            val kinds = followOneByOne(rule(), FEW_CLASSES)
            followAtOnce(rule(), FEW_CLASSES)

            assertThat(kinds).describedAs("without $off")
                .containsExactlyInAnyOrderElementsOf(always + kindOf.filterKeys { it !in off }.values)
        }
    }

    /** Returns the kinds of the findings on the way. */
    private fun followOneByOne(rule: InterfaceImplementationRegion, count: Int): Set<String> {
        val originals = randomClasses(count)
        val classes = originals.map { FixedImplementation(it) }
        val leftovers = mutableListOf<String>()
        // In the dense classes one fix can show a problem that the next one solves. The other test looks at the end of those.
        var clean = findings(ClassMemberOrder(), classes).let { found -> (0 until count).filter { it !in found }.toSet() }
        assertThat(clean.size).describedAs("classes to compare with ClassMemberOrder").isGreaterThan(count / 10)
        val kinds = mutableSetOf<String>()

        var isDone = false
        repeat(MAX_ROUNDS) {
            if (isDone) return@repeat
            val found = findings(rule, classes)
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
        assertThat(findings(rule, classes).map { (index, left) -> "${classes[index]}\n${left.first().message}" })
            .isEmpty()
        assertKeepsMembers(originals, classes)
        return kinds
    }

    private fun followAtOnce(rule: InterfaceImplementationRegion, count: Int) {
        val originals = randomClasses(count)
        val before = originals.map { FixedImplementation(it) }
        val report = findings(rule, before)
        val clean = findings(ClassMemberOrder(), before).let { found -> before.indices.filter { it !in found } }
        assertThat(report.values.count { it.size > 1 }).describedAs("classes with several findings").isGreaterThan(count / 4)
        val orders = mapOf<String, (List<PrintedFinding>) -> List<PrintedFinding>>(
            "in the order of the report" to { it },
            "in the opposite order" to { it.reversed() },
            "in a random order" to { it.shuffled(Random(SEED)) },
        )

        val leftovers = orders.flatMap { (name, order) ->
            val classes = originals.map { FixedImplementation(it) }
            report.forEach { (index, all) ->
                runCatching { classes[index].apply(order(all)) }
                    .onFailure {
                        throw AssertionError(listOf(name, all.joinToString("\n") { it.message }, before[index]).joinToString("\n"), it)
                    }
            }
            assertKeepsMembers(originals, classes)
            val own = findings(rule, classes)
            val others = findings(ClassMemberOrder(), classes).filterKeys { it in clean }
                .mapValues { (index, left) -> left.filterNot { classes[index].hid(it) } }.filterValues { it.isNotEmpty() }
            (own.toList() + others.toList()).map { (index, left) ->
                "$name, after ${classes[index].lastFix}\n${classes[index]}\n${left.first().message}"
            }
        }

        assertThat(leftovers.take(SHOWN)).describedAs("${leftovers.size} in all").isEmpty()
    }

    private fun randomClasses(count: Int): List<List<String>> = Random(SEED).let { random ->
        List(count) { RandomImplementation(random).lines() } + List(count) { RandomImplementation(random, isDense = true).lines() }
    }

    private fun assertKeepsMembers(originals: List<List<String>>, classes: List<FixedImplementation>) {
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
        const val FEW_CLASSES = 60
        const val MAX_ROUNDS = 20
        const val SHOWN = 6
        const val INTERFACES = """
            abstract class Base { open fun onBase() = Unit }
            interface One { fun onA(); fun onB(); fun onC() }
            interface Two { fun onC(); fun onD(); fun onE() }
            interface Three { fun onF() }
        """
        val SWITCHES_OFF = listOf(
            listOf("requireRegions"),
            listOf("checkFunctionOrder"),
            listOf("checkRegionOrder"),
            listOf("requireRegions", "checkFunctionOrder"),
            listOf("checkFunctionOrder", "checkRegionOrder"),
            listOf("requireRegions", "checkFunctionOrder", "checkRegionOrder"),
        )
    }
}

/** A finding at [line] of a class body. */
internal class PrintedFinding(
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
internal class RandomImplementation(
    private val random: Random,
    private val isDense: Boolean = false,
) {
    private val overrides = listOf("onA", "onB", "onC", "onD", "onE", "onF").shuffled(random).toMutableList()
    private var number = 0

    fun lines(): List<String> = if (isDense) dense() else sections()

    /** Little but large regions, with groups, properties and types in them. */
    private fun dense(): List<String> {
        val large = region(regionName(), List(random.nextInt(2, 6)) { element(depth = 0) }.flatten())
        val others = List(random.nextInt(3)) { implementation() }
        return (others + listOf(large)).shuffled(random).flatten()
    }

    private fun sections(): List<String> {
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

    private fun element(depth: Int): List<String> = when (random.nextInt(if (isDense) 14 else 12)) {
        0 -> listOf("private fun help${number++}() = 1")
        1 -> listOf("fun ${name()}(p: P${number++}) = 1")
        2 -> if (random.nextBoolean()) listOf("internal fun sync${number++}() = 1") else listOf("val v${number++} = 1")
        12 -> listOf("val v${number++} = 1")
        13 -> listOf("class T${number++} { }")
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
internal class FixedImplementation(
    private val source: FixedSource,
) {
    private val lines = source.lines
    private var lastMoved: List<Line> = emptyList()

    /** Everything that a fix has moved so far, and the regions that one has created. */
    private val moved = source.moved
    private val newRegions = source.newRegions

    constructor(code: List<String>) : this(FixedSource(code))

    var hadOneFinding = false
    var lastIdentity: String? = null
        private set

    /** How many findings with this identity there were before the fix. */
    var lastCount = 1
    var lastFix: String? = null
        private set

    /** [ClassMemberOrder] judges what a region holds by its name, so a new name can show a problem that was there before. */
    fun hid(problem: PrintedFinding): Boolean = lastFix.orEmpty().let { fix ->
        "name the region after" in fix ||
            ("write `" in fix && ", a private function, starts the region" in problem.message)
    }

    val members: List<String> get() = lines.map { it.text }.filterNot { it.startsWith("//") }

    override fun toString() = lines.joinToString("\n") { it.text }

    fun apply(finding: PrintedFinding) = apply(listOf(finding))

    /** Applies the fixes of [findings], which are all from one report, in this order. */
    fun apply(findings: List<PrintedFinding>) {
        lastIdentity = findings.last().identity
        lastFix = findings.joinToString("\n") { fixOf(it) } + ", in\n$this\n"
        source.startReport()
        // Every name means what it does before the fixes, so all of them are read first.
        findings.map { read(it) }.forEach { it() }
    }

    private fun fixOf(finding: PrintedFinding) = finding.message.substringAfter("Fix: ").removeSuffix(".")

    /** Reads the fix of one finding, and returns what applies it. */
    fun read(finding: PrintedFinding): () -> Unit {
        val fix = fixOf(finding)
        val emptied = DELETE.findAll(fix).toList().flatMap { match -> namesIn(match.groupValues[1]) }.map { regionNamed(it) }
        // The region that a fix calls "the region" or "the inner one".
        val first = regions().find { it.start == lines[finding.line] }
        val steps = fix.replace(DELETE, "").split(Regex(", and (?=move |put )| and (?=move )")).map { step -> read(step, first) }
        return {
            steps.fold(first) { subject, step -> step(subject) }
            emptied.filter { region -> region.start in lines && linesOf(region).all { it.text.startsWith("//") } }
                .forEach { lines -= setOf(it.start, it.end) }
        }
    }

    /** Reads one step, and returns what does it. The result of that is the region that the next step means with "it". */
    private fun read(step: String, subject: Markers?): (Markers?) -> Markers? {
        val newName = NEW_NAME.matchEntire(step)?.let { it.groupValues[1] }
            ?: if (step.startsWith("name the region after")) source.nextFeatureName() else null
        val around = MARKERS_AROUND.matchEntire(step)
        val leaving = LEAVING.matchEntire(step)
        return when {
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
        val (what, from, side) = match.destructured
        val others = namesIn(side).map { readOther(it) }
        val region = regionNamed(from)
        val moving = namesIn(what).map { memberNamed(it) }
        return { subject ->
            val isBelow = lines.indexOf(lastMoved.first()) > lines.indexOf(region.start)
            lines -= moving.toSet()
            val all = listOf(lastMoved) + others.mapNotNull { it() }.filter { it.first() in moved }
            lines.addAll(if (isBelow) all.maxOf { lines.indexOf(it.last()) } + 1 else all.minOf { lines.indexOf(it.first()) }, moving)
            subject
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
            isRegion(named) -> regionNamed(named).let { region -> { _ -> linesOf(region) - staying } }
            else -> namesIn(named).map { memberNamed(it) }.let { members -> { _ -> members } }
        }
        val target = if (into.isEmpty()) null else regionNamed(into)
        val place = readPlace(to)
        return { region ->
            val content = moving(region)
            lines -= content.toSet()
            val block = if (newRegion.isEmpty()) content else listOf(Line("// region $newRegion")) + content + Line("// endregion")
            lines.addAll(place(target ?: region), block)
            lastMoved = block
            // What stands in a region that moves only comes along.
            moved += if (block.first().text.startsWith("//")) block.take(1) else block
            if (newRegion.isNotEmpty()) newRegions[newRegion] = Markers(block.first(), block.last())
            target ?: region
        }
    }

    /** The others that "also go there" count only once they are there. */
    private fun readPlace(text: String): (Markers?) -> Int {
        fun others(word: String) = OTHERS.findAll(text).filter { it.groupValues[1] == word }.flatMap { namesIn(it.groupValues[2]) }
            .map { readOther(it) }.toList()

        val (above, below) = others("after") to others("before")
        val anchor = readAnchor(text.replace(OTHERS, ""))
        return { target ->
            fun present(others: List<() -> List<Line>?>) = others.mapNotNull { it() }.filter { it.first() in moved }
            present(above).maxOfOrNull { lines.indexOf(it.last()) + 1 } ?: present(below).minOfOrNull { lines.indexOf(it.first()) }
                ?: anchor(target)
        }
    }

    private fun readOther(name: String): () -> List<Line>? {
        if (name.startsWith("the new region ")) {
            return { newRegions[name.substringAfter('`').substringBefore('`')]?.let { linesIfPresent(it) } }
        }
        if (!isRegion(name)) return memberNamed(name).let { member -> { listOf(member).takeIf { member in lines } } }
        return regionNamed(name).let { region -> { linesIfPresent(region) } }
    }

    private fun readAnchor(place: String): (Markers?) -> Int {
        val (side, name) = NEXT_TO.matchEntire(place)?.destructured ?: return { target ->
            when (place) {
                "to the top of the class" -> 0
                "to the end of the class" -> lines.size
                else -> lines.indexOf(checkNotNull(target) { place }.end)
            }
        }
        val isBelow = side == "below"
        if (name ==
            "it"
        ) {
            return { region -> checkNotNull(region).let { if (isBelow) lines.indexOf(it.end) + 1 else lines.indexOf(it.start) } }
        }
        val next = if (isRegion(name)) regionNamed(name).let { if (isBelow) it.end else it.start } else memberNamed(name)
        return { _ -> lines.indexOf(next).also { check(it >= 0) { "$place is gone" } } + if (isBelow) 1 else 0 }
    }

    private fun wrap(name: String, content: List<Line>): Markers? {
        val region = Markers(Line("// region $name"), Line("// endregion"))
        lines.add(lines.indexOf(content.first()), region.start)
        lines.add(lines.indexOf(content.last()) + 1, region.end)
        return region
    }

    private fun rename(region: Markers, name: String): Markers {
        region.start.text = "// region $name"
        return region
    }

    private fun linesOf(region: Markers) = lines.subList(lines.indexOf(region.start), lines.indexOf(region.end) + 1).toList()

    private fun linesIfPresent(region: Markers) = if (region.start in lines) linesOf(region) else null

    /** Every region after the ones inside it. */
    private fun regions(): List<Markers> {
        val open = ArrayDeque<Line>()
        return lines.mapNotNull { line ->
            if (line.text.startsWith("// region")) open.addLast(line)
            if (line.text == "// endregion") Markers(open.removeLast(), line) else null
        }
    }

    /** The innermost region that fits the words, because a reader finds that one first. */
    private fun regionNamed(name: String): Markers {
        val (level, label, first) = checkNotNull(REGION.matchEntire(name)) { name }.destructured
        val twins = regions().filter { it.start.text == "// region $label" }
        fun isInside(region: Markers, other: Markers) = region != other && region.start in linesOf(other)
        val fitting = twins.filter { twin ->
            val around = twins.count { isInside(twin, it) }
            when (level) {
                "" -> true
                "outer " -> around == 0 && twins.any { isInside(it, twin) }
                "inner " -> around > 0 && twins.none { isInside(it, twin) }
                else -> around + 1 == level.takeWhile { it.isDigit() }.toInt()
            }
        }
        // Without the first function, the words have to fit one region only.
        if (first.isEmpty()) return fitting.single()
        val start = memberNamed(first)
        return fitting.first { region ->
            linesOf(region).let { inside -> inside.find { "fun " in it.text } ?: inside.find { !it.text.startsWith("//") } } == start
        }
    }

    private fun isRegion(name: String) = REGION.matches(name)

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
        const val LEVEL = "outer |inner |\\d+(?:nd|rd|th) outermost "
        const val REGION_NAME = "the (?:new |$LEVEL)?region `[^`]+`(?: that starts with `[^`]+`)?"
        const val MEMBERS = "(?:`[^`]+`(?:, | and )?)+"
        val REGION = Regex("the ($LEVEL|)region `([^`]+)`(?: that starts with (`[^`]+`))?")
        val NAME = Regex("$REGION_NAME|`[^`]+`")
        val DELETE = Regex(
            ", and delete ((?:$REGION_NAME(?:, | and )?)+?)(?:, which (?:is|are) then empty| once (?:it is|they are) empty)",
        )
        val DELETE_MARKERS = Regex("delete the markers of ($REGION_NAME)")
        val MARKERS_AROUND = Regex("put `// region (\\w+)` above (`[^`]+`) and `// endregion` below (it|`[^`]+`)")
        val NEW_NAME = Regex("write `// region (\\w+)`")
        val LEAVING = Regex("move ($MEMBERS) out of ($REGION_NAME), to the other side of (.+)")
        val OTHERS = Regex("(?:, )?(after|before) ((?:(?:$REGION_NAME|`[^`]+`)(?:, | and )?)+), which also (?:goes|go) there")
        val NEXT_TO = Regex("directly (above|below) ($REGION_NAME|`[^`]+`|it)")
        val MOVE = Regex(
            "move ($REGION_NAME|the region|that region|$MEMBERS)(?: without ($MEMBERS))?" +
                "(?: out of (?:$REGION_NAME|the region|that region))?" +
                "(?: into a new `// region (\\w+)`)?(?: (?:into|to the end of) ($REGION_NAME))?,? ?(.*)",
        )
    }
}
