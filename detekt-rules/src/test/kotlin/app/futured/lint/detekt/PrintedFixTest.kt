package app.futured.lint.detekt

import app.futured.lint.detekt.layout.withoutClasspath
import dev.detekt.test.TestConfig
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.kotlin.config.LanguageVersionSettingsImpl
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.random.Random

/**
 * Follows the printed fixes in random classes, word for word: one after the other until the rule has no finding,
 * and all of one report at once.
 * So a fix that leaves its own finding, empties a region, or changes the order of the properties fails here.
 */
class PrintedFixTest {

    @Test
    fun `following the printed fixes leaves no finding, loses no member and keeps the order of the properties`() {
        val originals = Random(SEED).let { random -> List(CLASSES) { RandomClass(random).fixed() } }
        val classes = originals.map { it.copy() }

        val leftovers = mutableListOf<String>()

        repeat(MAX_ROUNDS) { round ->
            findings(classes).forEach { (index, found) ->
                val klass = classes[index]
                assertThat(
                    found.map {
                        it.message
                    },
                ).describedAs("after ${klass.lastFix}\n$klass").noneMatch { "holds no declaration" in it }
                assertThat(found.map { it.signature }).describedAs("round $round, after ${klass.lastFix}\n$klass")
                    .doesNotContain(klass.lastSignature)
                if (klass.hadOneFinding &&
                    !isInterfaceRegionLeftBehind(klass, found.first())
                ) {
                    leftovers +=
                        "after ${klass.lastFix}\n$klass\n${found.first().message}"
                }
                klass.hadOneFinding = found.size == 1
                val next = found.first()
                runCatching { klass.apply(next) }.onFailure { throw AssertionError("${next.message}\n$klass", it) }
                assertKeepsMembers(listOf(originals[index]), listOf(klass))
            }
        }

        assertThat(leftovers).isEmpty()
        assertThat(findings(classes).map { (index, found) -> "${classes[index]}\n${found.first().message}" }).isEmpty()
        assertKeepsMembers(originals, classes)
    }

    @Test
    fun `all fixes of one report fit together, whatever the order somebody applies them in`() {
        val originals = Random(SEED).let { random -> List(CLASSES) { RandomClass(random).fixed() } }
        val before = originals.map { it.copy() }
        val report = findings(before)
        assertThat(report.values.count { it.size > 1 }).describedAs("classes with several findings").isGreaterThan(CLASSES / 4)
        val orders = mapOf<String, (List<Found>) -> List<Found>>(
            "in the order of the report" to { it },
            "in the opposite order" to { it.reversed() },
            "in a random order" to { it.shuffled(Random(SEED)) },
        )

        val leftovers = orders.flatMap { (name, order) ->
            val classes = originals.map { it.copy() }
            report.forEach { (index, all) ->
                runCatching { classes[index].apply(order(all)) }
                    .onFailure {
                        throw AssertionError(listOf(name, all.joinToString("\n") { it.message }, before[index]).joinToString("\n"), it)
                    }
            }
            assertKeepsMembers(originals, classes)
            findings(classes).filterNot { (index, left) -> isInterfaceRegionLeftBehind(classes[index], left.first()) }
                .map { (index, left) -> "$name, after ${classes[index].lastFix}\n${classes[index]}\n${left.first().message}" }
        }

        assertThat(leftovers.take(SHOWN)).describedAs("${leftovers.size} in all").isEmpty()
    }

    @Test
    fun `an extension getter adds no finding and takes none away`() {
        val classes = Random(SEED).let { random -> List(CLASSES) { RandomClass(random).fixed() } }
        val without = classes.map { it.withoutExtensionGetters() }
        assertThat(classes.zip(without).count { (one, other) -> one.members != other.members }).isGreaterThan(CLASSES / 4)

        fun signatures(all: List<FixedClass>) = findings(all).mapValues { (_, found) ->
            // A region that held only extension getters is empty without them.
            found.map { it.signature }.filterNot { "region marker empty" in it }
        }.filterValues { it.isNotEmpty() }

        assertThat(signatures(classes)).isEqualTo(signatures(without))
    }

    /** Like the two tests above, with fewer classes for each combination of switches. */
    @ParameterizedTest
    @ValueSource(
        strings = [
            "checkInitialization",
            "checkFunctionOrder",
            "checkTypePlacement",
            "checkOverloads",
            "checkUseCaseEntryPoint",
            "checkInitialization checkFunctionOrder",
            "checkInitialization checkTypePlacement",
            "checkFunctionOrder checkOverloads",
            "checkFunctionOrder checkTypePlacement checkUseCaseEntryPoint",
            "checkInitialization checkFunctionOrder checkTypePlacement checkOverloads checkUseCaseEntryPoint",
        ],
    )
    fun `the fixes fit together with a part of the order off, and move nothing because of it`(switches: String) {
        val off = switches.split(" ").toTypedArray()
        val originals = Random(SEED).let { random -> List(CLASSES_PER_COMBINATION) { RandomClass(random).fixed() } }
        val report = findings(originals, *off)
        assertThat(report).isNotEmpty()

        val leftovers = listOf<(List<Found>) -> List<Found>>({ it }, { it.reversed() }).flatMap { order ->
            val classes = originals.map { it.copy() }
            report.forEach { (index, all) ->
                runCatching { classes[index].apply(order(all)) }
                    .onFailure { throw AssertionError("${all.joinToString("\n") { it.message }}\n${originals[index]}", it) }
            }
            assertKeepsMembers(originals, classes)
            if ("checkInitialization" in off) {
                assertThat(classes).allSatisfy { klass ->
                    assertThat(klass.allMoved.filter { it.isInitialization() || it.startsWith("constructor") })
                        .describedAs("after ${klass.lastFix}\n$klass").isEmpty()
                }
            }
            findings(classes, *off).filterNot { (index, left) -> isInterfaceRegionLeftBehind(classes[index], left.first()) }
                .map { (index, left) -> "after ${classes[index].lastFix}\n${classes[index]}\n${left.first().message}" }
        }

        assertThat(leftovers.take(SHOWN)).describedAs("${leftovers.size} in all").isEmpty()
    }

    @Test
    fun `a fix leads to the right one of two regions when one of a name stands inside the other`() {
        val classes = listOf(
            // The outer region is the place.
            """
                // region Two
                // region Two
                fun help0(p: P0) = 1
                class T1 { }
                // endregion
                override fun onD() = Unit
                // endregion
            """,
            // The same place, and each starts with a function of its own.
            """
                // region Two
                fun save0(p: P0) = 1
                // region Two
                fun help1(p: P1) = 1
                class T2 { }
                // endregion
                fun save3(p: P3) = 1
                // endregion
            """,
            // The whole outer region moves.
            """
                // region Two
                // region Two
                private fun help0(p: P0) = 1
                // endregion
                private fun save1(p: P1) = 1
                // endregion
                fun load(p: P2) = 1
                fun find(p: P3) = 1
                fun save4(p: P4) = 1
            """,
            // Three of them.
            """
                // region Two
                // region Two
                // region Two
                fun help0(p: P0) = 1
                class T1 { }
                // endregion
                fun save2(p: P2) = 1
                // endregion
                fun save3(p: P3) = 1
                // endregion
            """,
        ).map { FixedClass(it.trimIndent().lines()) }

        val report = findings(classes)
        assertThat(report.keys).hasSize(classes.size)
        report.forEach { (index, found) -> classes[index].apply(found) }

        assertThat(
            findings(classes).map { (index, found) ->
                "after ${classes[index].lastFix}\n${classes[index]}\n${found.first().message}"
            },
        ).isEmpty()
    }

    @Test
    fun `the entries of an enum class stay first, whatever moves around them`() {
        val classes = listOf(
            """
                // region Work
                A, B;
                private fun help0() = 1
                // endregion
                fun load() = 1
                fun show() = 1
            """,
            """
                // region Work
                A, B;
                private fun help0() = 1
                private fun help1() = 1
                // endregion
                fun load() = 1
            """,
            """
                // region Work
                A, B;
                private fun help0() = 1
                val v1 = 1
                // endregion
                fun load() = 1
                fun show() = 1
            """,
            """
                // region Work
                A, B;
                internal fun help0() = 1
                internal fun help1() = 1
                class T2 { }
                // endregion
                fun load() = 1
            """,
            """
                A, B;
                // region Work
                fun load() = 1
                // endregion
                private fun help0() = 1
                // region Save
                fun show() = 1
                val v1 = 1
                // endregion
            """,
        ).map { FixedClass(it.trimIndent().lines(), kind = "enum class", supertypes = "") }
        val report = findings(classes)
        assertThat(report.keys).hasSize(classes.size)

        listOf<(List<Found>) -> List<Found>>({ it }, { it.reversed() }).forEach { order ->
            val fixed = classes.map { it.copy() }
            report.forEach { (index, found) -> fixed[index].apply(order(found)) }

            assertThat(fixed).allSatisfy { assertThat(it.members.first()).describedAs("after ${it.lastFix}\n$it").isEqualTo(ENTRIES) }
            assertKeepsMembers(classes, fixed)
            assertThat(
                findings(fixed).map { (index, found) ->
                    "after ${fixed[index].lastFix}\n${fixed[index]}\n${found.first().message}"
                },
            ).isEmpty()
        }
    }

    /**
     * The one case where a fix may lead to a new finding: the last public function leaves a region with an interface region in it.
     * The outer region then has the place of the interface. `InterfaceImplementationRegion` asks to move the inner one out.
     */
    private fun isInterfaceRegionLeftBehind(klass: FixedClass, found: Found) =
        klass.lastFix.orEmpty().substringBefore(", in\n").contains(" directly ") && found.message.startsWith("The region ") &&
            ", the implementation of an interface, stands above " in found.message

    private fun assertKeepsMembers(originals: List<FixedClass>, classes: List<FixedClass>) {
        originals.zip(classes).forEach { (before, after) ->
            val members = before.members
            assertThat(after.members).describedAs("after ${after.lastFix}\n$after").containsExactlyInAnyOrderElementsOf(members)
            assertThat(
                after.members.filter {
                    it.isInitialization()
                },
            ).describedAs("after ${after.lastFix}\n$after").isEqualTo(members.filter { it.isInitialization() })
        }
    }

    private fun findings(classes: List<FixedClass>, vararg off: String): Map<Int, List<Found>> {
        val code =
            "$INTERFACES\n" +
                classes.withIndex().joinToString("\n") { (index, klass) -> "${klass.kind} K$index${klass.supertypes} {\n$klass\n}" }
        val config = TestConfig(*off.map { it to false }.toTypedArray())
        val starts = code.lines().withIndex().filter { it.value.matches(HEADER) }.map { it.index }
        return withoutClasspath(code) { file -> ClassMemberOrder(config).visitFile(file, LanguageVersionSettingsImpl.DEFAULT) }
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
        const val CLASSES_PER_COMBINATION = 60
        const val MAX_ROUNDS = 20
        const val SHOWN = 6
        val HEADER = Regex("(?:enum )?class K\\d+ .*")
        val INTERFACES = """
            package com.example.core.usecase
            interface Actions { fun onA(); fun onB() }
            interface Other { fun onC(); fun onD() }
            interface UseCase { fun execute() }
            interface FlowUseCase { fun build() }
            typealias Task = UseCase
        """.trimIndent()
    }
}

/** A finding at [line] of a class body. */
internal class Found(
    val signature: String,
    val message: String,
    val line: Int,
)

private const val ENTRIES = "A, B;"

/** Random members, one on a line, in regions up to two deep, with names that repeat so that there are overloads and equal regions. */
private class RandomClass(
    private val random: Random,
) {
    private val lines = mutableListOf<String>()
    private val entryPoint = listOf("UseCase" to "execute", "FlowUseCase" to "build", "Task" to "execute").random(random)
        .takeIf { random.nextInt(6) == 0 }
    private val overrides = if (entryPoint == null) mutableListOf("onA", "onB", "onC", "onD") else mutableListOf()
    private val single = mutableListOf("constructor(p: P0)", "constructor(p: Q0)", "companion object { }")
    private var number = 0

    fun fixed(): FixedClass {
        repeat(random.nextInt(2, 7)) { if (random.nextInt(3) == 0) region() else member() }
        if (entryPoint == null) return FixedClass(lines)
        val outside = (0..lines.size).filter { at ->
            lines.take(at).count { it.startsWith("// region") } ==
                lines.take(at).count { it == "// endregion" }
        }
        lines.add(outside.random(random), "override fun ${entryPoint.second}() = Unit")
        return FixedClass(lines, supertypes = " : ${entryPoint.first}")
    }

    private fun region(isInside: Boolean = false) {
        val name = listOf("Work", "Work", "Save", "Actions", "Other").random(random)
        lines += "// region $name"
        repeat(random.nextInt(1, 5)) { if (!isInside && random.nextInt(4) == 0) region(isInside = true) else member() }
        lines += "// endregion"
    }

    private fun member() {
        val id = number++
        val name = listOf("load", "find", "String.load", "help$id", "save$id").random(random)
        val function = "fun $name(p: P$id) = 1"
        lines += when (random.nextInt(13)) {
            0 -> "val v$id = 1"
            1 -> if (random.nextBoolean()) "init { }" else "val v$id get() = 1"
            2 -> "class T$id { }"
            3 -> single.removeRandom() ?: "class T$id { }"
            4, 5 -> overrides.removeRandom()?.let { "override fun $it() = Unit" } ?: function
            6 -> "internal $function"
            7, 8 -> "private $function"
            12 -> "val String.g$id get() = 1"
            else -> function
        }
    }

    private fun MutableList<String>.removeRandom(): String? = if (isEmpty()) null else removeAt(random.nextInt(size))
}

/** A class body that does what a fix says, in the words of the fix. */
internal class FixedClass(
    private val source: FixedSource,
) {
    val kind: String get() = source.kind
    val supertypes: String get() = source.supertypes

    private val lines = source.lines
    private val moved = source.moved

    constructor(code: List<String>, kind: String = "class", supertypes: String = " : Actions, Other") :
        this(FixedSource(code, kind, supertypes))

    /** The members that any fix has moved. */
    val allMoved = mutableSetOf<String>()

    var hadOneFinding = false
    var lastSignature: String? = null
        private set
    var lastFix: String? = null
        private set

    val members: List<String> get() = lines.map { it.text }.filterNot { it.startsWith("//") }

    override fun toString() = lines.joinToString("\n") { it.text }

    fun copy() = FixedClass(source.copy())

    fun withoutExtensionGetters() = FixedClass(source.copy { !it.isExtensionGetter() })

    fun apply(found: Found) = apply(listOf(found))

    /** Applies the fixes of [all], which are from one report, in this order. */
    fun apply(all: List<Found>) {
        lastSignature = all.last().signature
        lastFix = all.joinToString("\n") { fixOf(it) } + ", in\n$this\n"
        moved.clear()
        // Every name means what it does before the fixes, so all of them are read first.
        all.map { read(it) }.forEach { it() }
    }

    /** Reads the fix of one finding, and returns what applies it. */
    fun read(found: Found): () -> Unit =
        if (fixOf(found).startsWith("delete both markers")) readEmptyRegion(found) else read(fixOf(found), lines[found.line])

    /** The finding is at one of the two markers. */
    private fun readEmptyRegion(found: Found): () -> Unit {
        val region = regions().single { lines[found.line] in listOf(it.start, it.end) }
        return { lines -= setOf(region.start, region.end) }
    }

    /** The first way to fix it, without explanations. */
    private fun fixOf(found: Found) = found.message.substringAfter("Fix: ").removeSuffix(".").substringBefore(". Or move ")
        .substringBefore(". The interface overrides ").substringBefore(", or put it below").replace(", or into a region of its own", "")
        .removeSuffix(", and keep the properties and `init` blocks in their order")

    /** Reads the [fix] of a finding at the line [reported]. */
    private fun read(fix: String, reported: Line): () -> Unit {
        val emptied = DELETE.findAll(fix).toList().flatMap { match -> namesIn(match.groupValues[1]) }.map { regionNamed(it) }
        val steps = mutableListOf<() -> Unit>()
        var source: Markers? = null
        fix.replace(DELETE, "").removePrefix("move ").split(", and ").forEach { text ->
            val step = checkNotNull(STEP.matchEntire(text)) { text }
            val (what, from, place) = step.destructured
            // Something that makes room only leaves the region if another fix has not taken it out yet.
            val leaves = if (from == "that region") source else from.ifEmpty { null }?.let { regionNamed(it) }
            val isMakingRoom = leaves != null && steps.isNotEmpty()
            val (moving, putting) = if (LATE.containsMatchIn(place)) {
                readRaise(what, place, reported)
            } else {
                readMoving(what, leaves) to readPlace(place)
            }
            val isDone = readIsDone(place, leaves)
            steps += {
                val whatMoves = moving().filter { !isMakingRoom || it in linesOf(checkNotNull(leaves)) }
                if (whatMoves.isNotEmpty() && !isDone(whatMoves)) put(whatMoves, putting)
            }
            source = targetRegionOf(place) ?: leaves
        }
        return {
            steps.forEach { it() }
            emptied.filter { region -> region.start in lines && linesOf(region).all { it.text.startsWith("//") } }
                .forEach { lines -= setOf(it.start, it.end) }
        }
    }

    /** The region that a [place] is next to. */
    private fun targetRegionOf(place: String): Markers? =
        TARGET.matchEntire(place)?.groupValues?.get(2)?.let { namesIn(it).first() }?.takeIf { it.matches(REGION) }?.let { regionNamed(it) }

    /** The [place] is found after the lines are gone from their old one. */
    private fun put(whatMoves: List<Line>, place: () -> Int) {
        lines -= whatMoves.toSet()
        lines.addAll(place(), whatMoves)
        moved += whatMoves
        allMoved += whatMoves.map { it.text }
    }

    /**
     * Returns whether another fix has moved something already, so that it stands below or above what this [place] names.
     * What has to [leave][from] a region must be outside it too, because it can have moved together with that region.
     */
    private fun readIsDone(place: String, from: Markers?): (List<Line>) -> Boolean {
        val (side, name) = LOOSE.matchEntire(place)?.destructured ?: return { false }
        val edge = edgeOf(name, side)
        return { what ->
            val stillInside = from?.let { linesOf(it) }.orEmpty()
            what.all {
                it in moved && it !in stillInside &&
                    if (side == "below") lines.indexOf(it) > lines.indexOf(edge) else lines.indexOf(it) < lines.indexOf(edge)
            }
        }
    }

    /** Reads what moves up to the other properties, and where that is. */
    private fun readRaise(what: String, place: String, reported: Line): Pair<() -> List<Line>, () -> Int> {
        val late = readLate(what, reported)
        return { late } to readTop(place, late.first())
    }

    /** Reads the properties and `init` blocks that move up. They end with the one [reported], and the fix says how many they are. */
    private fun readLate(what: String, reported: Line): List<Line> {
        val group = GROUP.matchEntire(what)?.destructured
        val upToReported = lines.take(lines.indexOf(reported) + 1).filter { it.text.isInitialization() }
        if (group == null) {
            check(reported in linesNamed(what)) { "$what is not ${reported.text}" }
            return listOf(reported)
        }
        val (count, first, last) = group
        val late = upToReported.takeLast(count.toInt())
        check(late.first() in linesNamed(first)) { "$first is not ${late.first().text}" }
        check(if (last == "this `init` block") reported.text == INIT else reported in linesNamed(last)) { "$last is not ${reported.text}" }
        return late
    }

    /** Reads the place above the functions, below what stands above the [first] late property now. */
    private fun readTop(place: String, first: Line): () -> Int {
        if (place.startsWith("to the top of the class")) return { 0 }
        val above = lines.take(lines.indexOf(first))
        val last = if (place.startsWith("up to the other properties")) {
            above.last { it.text.isInitialization() }
        } else {
            above.single { it.text == ENTRIES }
        }
        return { lines.indexOf(last) + 1 }
    }

    /** Reads what moves, and returns what finds its lines when it does. By then a region can hold more or less. */
    private fun readMoving(what: String, from: Markers?): () -> List<Line> {
        val items = ITEM.findAll(what).toList()
        // Every `init` block has the same name, so all members of the list are read together.
        val members = membersNamed(items.map { it.groupValues[1] }.filterNot { it.matches(REGION) }, from).toMutableList()
        val parts = items.map { match ->
            val (name, inBrackets, open) = match.destructured
            if (name.matches(REGION)) {
                readRegion(regionNamed(name), namesIn(inBrackets + open))
            } else {
                members.removeAt(0).let {
                    { listOf(it) }
                }
            }
        }
        return { parts.flatMap { it() }.distinct() }
    }

    private fun readRegion(region: Markers, without: List<String>): () -> List<Line> {
        val (nested, members) = without.partition { it.matches(REGION) }
        val stayingRegions = nested.map { regionNamed(it) }
        val staying = membersNamed(members, region)
        return { partOf(region, stayingRegions.flatMap { linesOf(it) } + staying) }
    }

    /** The [region] with all it holds but for those [staying]. A region inside goes with what it holds. */
    private fun partOf(region: Markers, staying: List<Line>): List<Line> {
        val inside = linesOf(region)
        val markers = regions().filter { it.start in inside && it.start != region.start }
            .filter { linesOf(it).drop(1).dropLast(1).all { line -> line in staying } }
        return inside - staying.toSet() - markers.flatMap { listOf(it.start, it.end) }.toSet()
    }

    /** Reads a place, and returns what finds the index in the lines, between those that also go there. */
    private fun readPlace(place: String): () -> Int {
        if (place.startsWith("to the end of the class") && !TARGET.matches(place)) {
            val (after, before) = Regex(
                "(?:, after (.+?))??(?:(?:,| and) before (.+))?, which.*",
            ).matchEntire(place.removePrefix("to the end of the class"))
                ?.destructured?.let { (after, before) -> readOthers(after, "below") to readOthers(before, "above") }
                ?: (readOthers("", "below") to readOthers("", "above"))
            return {
                val there = lines.takeLastWhile { it in moved }
                after(there).maxOfOrNull { lines.indexOf(it) + 1 } ?: before(there).minOfOrNull { lines.indexOf(it) } ?: lines.size
            }
        }
        val (side, target, others) = checkNotNull(TARGET.matchEntire(place)) { place }.destructured
        val edges = namesIn(target).map { edgeOf(it, side) }
        val between = readOthers(others, side)
        val isEnd = place.startsWith("to the end of the class")
        return {
            check(edges.first() in lines) { "$place is gone" }
            val marks = edges.filter { it in lines }.map { lines.indexOf(it) }
            if (isEnd) {
                lines.size
            } else if (side == "below") {
                val there = lines.drop(marks.max() + 1).takeWhile { it in moved }
                (marks + between(there).map { lines.indexOf(it) }).max() + 1
            } else {
                val there = lines.take(marks.min()).takeLastWhile { it in moved }
                (marks + between(there).map { lines.indexOf(it) }).min()
            }
        }
    }

    /** Reads the [others] that go to the same place. The result finds those of them that are there already, by name or by kind. */
    private fun readOthers(others: String, side: String): (List<Line>) -> List<Line> {
        val named = namesIn(others).map { edgeOf(it, side) }
        val kinds = KIND.findAll(others).map { START_OF_KIND.getValue(it.groupValues[1]) }.toList()
        return { there ->
            val inRegions = regions().flatMap { linesOf(it) }.toSet()
            named.filter { it in moved && it in lines } +
                there.filter { line -> line !in inRegions && kinds.any { line.text.startsWith(it) } }
        }
    }

    /** The line to go [side] of, where a region counts with its markers. */
    private fun edgeOf(name: String, side: String): Line =
        if (name.matches(REGION)) regionNamed(name).let { if (side == "below") it.end else it.start } else memberNamed(name)

    private fun linesOf(region: Markers): List<Line> =
        if (region.start in lines) lines.subList(lines.indexOf(region.start), lines.indexOf(region.end) + 1).toList() else emptyList()

    /** Every region after the ones inside it. */
    private fun regions(): List<Markers> {
        val open = ArrayDeque<Line>()
        return lines.mapNotNull { line ->
            if (line.text.startsWith("// region")) open.addLast(line)
            if (line.text == "// endregion") Markers(open.removeLast(), line) else null
        }
    }

    private fun namesIn(names: String) = NAME.findAll(names).map { it.value }.toList()

    /** The innermost region that fits the words, because a reader finds that one first. */
    private fun regionNamed(name: String): Markers {
        val (level, label, first) = checkNotNull(TWIN.matchEntire(name)) { name }.destructured
        val twins = regions().filter { it.start.text == "// region $label" }
        return twins.filter { twin ->
            val around = twins.count { it != twin && twin.start in linesOf(it) }
            when (level) {
                "" -> true
                "outer " -> around == 0 && twins.any { it != twin && it.start in linesOf(twin) }
                "inner " -> around > 0 && twins.none { it != twin && it.start in linesOf(twin) }
                else -> around + 1 == level.takeWhile { it.isDigit() }.toInt()
            }
        }.first { first.isEmpty() || startOf(it) in linesNamed(first) }
    }

    private fun startOf(region: Markers) = linesOf(region).filterNot { it.text.startsWith("//") }.let { inside ->
        inside.find { "fun " in it.text } ?: inside.find { it.text != INIT } ?: inside.firstOrNull()
    }

    /** Every `init` block has the same name. */
    private fun linesNamed(name: String) =
        if (name == "the `init` block") lines.filter { it.text == INIT } else listOf(memberNamed(name))

    private fun membersNamed(names: List<String>, region: Markers?): List<Line> {
        val initializers = (region?.let { linesOf(it) }.orEmpty() + lines).filter { it.text == INIT }.distinct().toMutableList()
        return names.map { if (it == "the `init` block") initializers.removeAt(0) else memberNamed(it) }
    }

    private fun memberNamed(name: String): Line = when (name) {
        "the final `init` block" -> lines.last { it.text == INIT }
        "the `init` block" -> lines.first { it.text == INIT }
        "the enum entries" -> lines.single { it.text == ENTRIES }
        "the companion object" -> lines.single { it.text.startsWith("companion") }
        "the secondary constructor" -> lines.single { it.text.startsWith("constructor") }
        else -> {
            val label = name.trim('`').substringBefore('(')
            val type = name.substringAfter('(', "").substringBefore(')')
            lines.single { line -> Regex("""\b$label\b.*""" + if (type.isEmpty()) "" else """: $type\).*""").containsMatchIn(line.text) }
        }
    }

    private companion object {
        const val INIT = "init { }"
        val REGION = Regex("^the (?:$LEVEL)?region .*")
        const val LEVEL = "outer |inner |\\d+(?:nd|rd|th) outermost "
        const val MEMBER = "the enum entries|the final `init` block|the `init` block|the companion object|the secondary constructor|`[^`]+`"
        const val REGION_NAME = "the (?:$LEVEL)?region `[^`]+`(?: that starts with (?:$MEMBER))?"
        const val LIST = "(?:$REGION_NAME|$MEMBER)(?:(?:, | and )(?:$REGION_NAME|$MEMBER))*"
        const val COUNT = "the \\d+ (?:public|internal or protected|private) functions"
        const val OTHERS = "(?:$REGION_NAME|$MEMBER|$COUNT)(?:(?:, | and )(?:$REGION_NAME|$MEMBER|$COUNT))*"
        val KIND = Regex("the \\d+ (public|internal or protected|private) functions")
        val START_OF_KIND = mapOf("public" to "fun ", "internal or protected" to "internal fun ", "private" to "private fun ")
        val LATE = Regex("^to the top of the class(?!, above)|^up to the other properties|^up, directly below the enum entries")
        val GROUP = Regex("the (\\d+) properties and `init` blocks from ($MEMBER) to ($MEMBER|this `init` block), in their order,")
        val TWIN = Regex("the ($LEVEL|)region `([^`]+)`(?: that starts with ($MEMBER))?")
        val NAME = Regex("$REGION_NAME|$MEMBER")
        val DELETE = Regex(", and delete ($LIST)(?:, which (?:is|are) then empty| once (?:it is|they are) empty)")
        val ITEM = Regex("($REGION_NAME|$MEMBER)(?: \\(without (.+?)\\)(?=, | and |$)| without (.+)$)?")
        val STEP = Regex(
            "(.+?)(?: out of ($REGION_NAME|that region),?)? " +
                "((?:to the (?:top|end) of the class, )?(?:directly )?(?:above|below) .+|(?:to the top|to the end|up to|up,) .+)",
        )
        val LOOSE = Regex("(above|below) ($REGION_NAME|$MEMBER)")
        val TARGET = Regex(
            "(?:to the (?:top|end) of the class, )?(?:directly )?(above|below) ($LIST)" +
                "(?:, (?:after|before) ($OTHERS), which also goe?s? there)?",
        )
    }
}

private fun String.isInitialization() = (startsWith("val ") && !isExtensionGetter()) || startsWith("init ")

private fun String.isExtensionGetter() = startsWith("val String.")
