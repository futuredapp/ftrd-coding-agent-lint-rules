package app.futured.lint.detekt

import app.futured.lint.detekt.layout.withoutClasspath
import dev.detekt.test.TestConfig
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.kotlin.config.LanguageVersionSettingsImpl
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import kotlin.random.Random

/**
 * Follows the printed fixes in random files, word for word, until the rule has no finding.
 * So a fix that leaves its own finding, empties a region or changes the order of the properties fails here.
 * A second test applies all fixes of one report at once, in several orders, before it runs the rule again.
 * Both run with switches off too.
 */
class FileFixTest {

    @ParameterizedTest
    @ValueSource(ints = [47, 48, 49])
    fun `following the printed fixes leaves no finding, loses no declaration and keeps the order of the properties`(seed: Int) {
        val random = Random(seed)
        val failures = List(FILES) {
            val file = FixedFile(randomFile(random), NAMES.random(random))
            runCatching { follow(file) }.exceptionOrNull()?.message
        }.filterNotNull()

        assertThat(failures.take(SHOWN)).describedAs("${failures.size} of $FILES files").isEmpty()
    }

    @ParameterizedTest
    @ValueSource(ints = [47, 48, 49])
    fun `the fixes of one report fit together in any order, and each one changes the file`(seed: Int) {
        val random = Random(seed)
        val failures = List(FILES) {
            val lines = randomFile(random)
            val name = NAMES.random(random)
            runCatching { applyAll(lines, name, random) }.exceptionOrNull()?.message
        }.filterNotNull()

        assertThat(failures.take(SHOWN)).describedAs("${failures.size} of $FILES files").isEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "checkFileName", "checkFunctionOrder", "checkOverloads", "checkPreviews",
            "checkFunctionOrder checkOverloads", "checkFunctionOrder checkPreviews", "checkOverloads checkPreviews",
            "checkFileName checkFunctionOrder checkOverloads checkPreviews",
        ],
    )
    fun `the fixes are as good with switches off`(switches: String) {
        val off = switches.split(" ")
        val random = Random(switches.hashCode())
        val failures = List(SWITCHED_FILES) {
            val lines = randomFile(random)
            val name = NAMES.random(random)
            runCatching {
                val messages = findings(FixedFile(lines, name), off).map { it.message }
                assertThat(messages).noneMatch { message -> off.any { CATEGORIES.getValue(it).containsMatchIn(message) } }
                applyAll(lines, name, random, off)
                follow(FixedFile(lines, name), off)
            }.exceptionOrNull()?.message
        }.filterNotNull()

        assertThat(failures.take(SHOWN)).describedAs("${failures.size} of $SWITCHED_FILES files").isEmpty()
    }

    /** Each of them once had a declaration with nothing next to it that a fix could name. */
    @ParameterizedTest(name = "{0}.kt")
    @MethodSource("filesWithoutAnchor")
    fun `finds a place to name when nothing around a declaration stays`(name: String, code: String) {
        val lines = code.trimIndent().lines()
        applyAll(lines, name, Random(SEED))
        follow(FixedFile(lines, name))
    }

    @Test
    fun `a switch adds no finding to a file that is right without it`() {
        val random = Random(SEED)
        val failures = List(SWITCHED_FILES) {
            val file = FixedFile(randomFile(random), NAMES.random(random))
            runCatching {
                follow(file)
                (SWITCHES.map { listOf(it) } + listOf(SWITCHES)).forEach { off ->
                    assertThat(findings(file, off).map { it.message }).describedAs("$off off in ${file.name}.kt\n$file").isEmpty()
                }
            }.exceptionOrNull()?.message
        }.filterNotNull()

        assertThat(failures.take(SHOWN)).describedAs("${failures.size} of $SWITCHED_FILES files").isEmpty()
    }

    private fun applyAll(lines: List<String>, name: String, random: Random, off: List<String> = emptyList()) {
        val original = FixedFile(lines, name)
        val report = findings(original, off)
        val state = listOf("$name.kt", "$original", *report.map { it.message }.toTypedArray()).joinToString("\n")
        report.forEach { found ->
            val single = FixedFile(lines, name)
            runCatching { single.apply(found) }.onFailure { throw AssertionError(state, it) }
            assertThat("${single.name} $single").describedAs("no change by ${found.message}\n$state").isNotEqualTo("$name $original")
        }
        listOf(report, report.reversed(), report.shuffled(random)).forEach { order ->
            val file = FixedFile(lines, name)
            runCatching { file.applyAll(order) }.onFailure { throw AssertionError(state, it) }
            val after = "$state\nin the order ${order.map { it.signature }}\n$file"
            // A new name for the file is a new start, because then another declaration may be the main one.
            if (file.name == name) assertThat(findings(file, off).map { it.message }).describedAs(after).isEmpty()
            assertThat(file.declarations).describedAs(after).containsExactlyInAnyOrderElementsOf(original.declarations)
        }
    }

    private fun follow(file: FixedFile, off: List<String> = emptyList()) {
        val before = file.declarations
        val classFindings = classFindings(file)
        var hadOne = false
        var rounds = 0
        while (true) {
            val found = findings(file, off)
            val state = listOf("after ${file.lastFix}", "$file", *found.map { it.message }.toTypedArray()).joinToString("\n")
            assertThat(found.map { it.message }).describedAs(state).noneMatch { "holds no declaration" in it }
            assertThat(found.map { it.signature }).describedAs(state).doesNotHaveDuplicates().doesNotContain(file.lastSignature)
            if (hadOne) assertThat(found).describedAs("a new finding $state").isEmpty()
            if (found.isEmpty()) break
            assertThat(rounds++).describedAs(state).isLessThan(MAX_ROUNDS)
            hadOne = found.size == 1
            runCatching { file.apply(found.first()) }.onFailure { throw AssertionError(state, it) }
        }
        assertThat(file.declarations).containsExactlyInAnyOrderElementsOf(before)
        assertThat(file.declarations.filter { it.startsWith("val ") }).isEqualTo(before.filter { it.startsWith("val ") })
        assertThat(classFindings(file)).isEqualTo(classFindings)
    }

    private fun findings(file: FixedFile, off: List<String>): List<FoundInFile> = runCatching {
        withoutClasspath("$HEADER\n$file") {
            it.virtualFile.rename(null, "${file.name}.kt")
            val switches = TestConfig(*off.map { key -> key to false }.toTypedArray())
            FileDeclarationOrder(switches).visitFile(it, LanguageVersionSettingsImpl.DEFAULT)
        }.map { FoundInFile(it.entity.signature, it.message) }
    }.getOrElse { throw AssertionError("the rule failed in ${file.name}.kt\n$file\n${it.stackTraceToString().take(TRACE)}", it) }

    private fun classFindings(file: FixedFile): Set<String> =
        withoutClasspath("$HEADER\n$file") { ClassMemberOrder().visitFile(it, LanguageVersionSettingsImpl.DEFAULT) }
            .map { it.message }.toSet()

    /**
     * Random declarations, one on a line, in regions up to two deep.
     * Names repeat, so there are overloads and equal regions, also nested ones.
     */
    private fun randomFile(random: Random): List<String> {
        val types = mutableListOf(
            "interface Main { fun a(): MainArgs; fun b(): MainResult }",
            "class DefaultMain : Main { private fun h() = 1; fun x() = 1 }",
            "class Search { fun a(): MainArgs = x; fun b(): MainResult = x }",
            "data class MainArgs(val x: Int)",
            "enum class MainResult { ONE }",
            "@IncludeErrors sealed interface MainTemplate",
            "private class Helper",
            "class Names : PreviewParameterProvider<Int>",
            "@Composable fun Ui() { }",
            "@Composable internal fun Ui(p: String) { }",
            "@Composable fun Parts() = 1",
            "class Odd : Missing()",
            "internal object Samples",
            "internal fun sample() = detail()",
            "private fun detail() = Samples",
        )
        var number = 0
        val lines = mutableListOf<String>()

        fun declaration() {
            val id = number++
            val function = "fun ${listOf("load", "find", "help$id", "save$id").random(random)}(p: P$id) = 1"
            lines += when (random.nextInt(16)) {
                0, 1, 2, 3, 4 -> if (types.isEmpty()) function else types.removeAt(random.nextInt(types.size))
                5 -> "val v$id = 1"
                6 -> "typealias A$id = Int"
                7 -> "@Preview $function"
                8 -> "@Preview private $function"
                9 -> "internal $function"
                10, 11 -> "private $function"
                12 -> "@Preview fun help$id(p: P$id) = ${listOf("sample", "detail").random(random)}()"
                13 -> "internal fun help$id(p: P$id) = sample()"
                else -> function
            }
        }

        fun region(isInner: Boolean) {
            val name = listOf("Work", "Work", "Save", "Main").random(random)
            lines += "// region $name"
            val isForPreviews = random.nextInt(4) == 0
            repeat(random.nextInt(1, 5)) {
                when {
                    !isInner && random.nextInt(4) == 0 -> region(isInner = true)
                    isForPreviews && random.nextInt(3) > 0 -> lines += "@Preview fun save$number(p: P${number++}) = sample()"
                    else -> declaration()
                }
            }
            lines += "// endregion"
        }
        repeat(random.nextInt(2, 8)) { if (random.nextInt(3) == 0) region(isInner = false) else declaration() }
        return lines
    }

    private companion object {
        const val FILES = 60
        const val SWITCHED_FILES = 12
        const val SEED = 47

        /** What only the messages of each switch say. */
        val CATEGORIES = mapOf(
            "checkFileName" to Regex("rename the file"),
            "checkFunctionOrder" to Regex(
                "(?:private|internal|public) functions?, stands (?:above|below) .*(?:private|internal|public) functions?, in" +
                    "|holds (?:private|internal|public) .*its sections",
            ),
            "checkOverloads" to Regex("is separated from its overload|directly (?:above|below)"),
            "checkPreviews" to Regex("^`[^`]+`, a preview|which holds previews|^The region [^,]+, a group of previews, "),
        )
        val SWITCHES = CATEGORIES.keys.toList()
        const val TRACE = 1_000

        @JvmStatic
        fun filesWithoutAnchor() = listOf(
            Arguments.of(
                "Main",
                """
                    // region Work
                    // region Work
                    @Preview fun save0(p: P0) = sample()
                    // endregion
                    @Preview fun save1(p: P1) = sample()
                    internal object Samples
                    // endregion
                    // region Work
                    fun help3(p: P3) = 1
                    @Preview fun save4(p: P4) = sample()
                    @Preview fun save5(p: P5) = sample()
                    // endregion
                    internal fun help7(p: P7) = sample()
                    @IncludeErrors sealed interface MainTemplate
                """,
            ),
            Arguments.of(
                "Ui",
                """
                    // region Work
                    // region Save
                    interface Main { fun a(): MainArgs; fun b(): MainResult }
                    data class MainArgs(val x: Int)
                    // endregion
                    private fun load(p: P5) = 1
                    // endregion
                    fun load(p: P15) = 1
                    class DefaultMain : Main { private fun h() = 1; fun x() = 1 }
                """,
            ),
            Arguments.of(
                "Things",
                """
                    // region Work
                    // region Main
                    @Preview fun help0(p: P0) = 1
                    internal fun load(p: P2) = 1
                    @Preview private fun find(p: P3) = 1
                    // endregion
                    enum class MainResult { ONE }
                    // endregion
                    @Preview private fun load(p: P5) = 1
                    internal object Samples
                """,
            ),
        )

        /** Things has no declaration of its name, so there the types have to prove the main one, or nothing does. */
        val NAMES = listOf("Main", "Search", "Ui", "Parts", "Things", "MainTemplate")
        const val SHOWN = 5
        const val MAX_ROUNDS = 25
        val HEADER = """
            import androidx.compose.runtime.Composable
            import androidx.compose.ui.tooling.preview.Preview
            import androidx.compose.ui.tooling.preview.PreviewParameterProvider
            import com.example.core.outcome.IncludeErrors
        """.trimIndent()
    }
}

private class FoundInFile(
    val signature: String,
    val message: String,
) {
    val fix = message.substringAfter("Fix: ").removeSuffix(".").substringBefore(", or put it below")
}

/** A file that does what a fix says, in the words of the fix. */
private class FixedFile(
    code: List<String>,
    var name: String,
) {
    /** Compared by identity, because two markers can have the same text. */
    private class Line(
        val text: String,
    )

    private class Markers(
        val start: Line,
        val end: Line,
    )

    private class Move(
        val moving: () -> List<Line>,
        val isBelow: Boolean,
        val next: Line,
    )

    private class Edit(
        val newName: String? = null,
        val moves: List<Move> = emptyList(),
        val emptied: List<Markers> = emptyList(),
        val maybeEmptied: List<Markers> = emptyList(),
    )

    private val lines = code.map { Line(it) }.toMutableList()
    var lastSignature: String? = null
        private set
    var lastFix: String? = null
        private set

    val declarations: List<String> get() = lines.map { it.text }.filterNot { it.isMarker() }

    override fun toString() = lines.joinToString("\n") { it.text }

    fun apply(found: FoundInFile) {
        lastSignature = found.signature
        lastFix = "${found.fix}, in $name.kt\n$this\n"
        applyAll(listOf(found))
    }

    /** The names in the fixes are those of the file before the first of them, as for a reader of the report. */
    fun applyAll(report: List<FoundInFile>) {
        val edits = report.map { editOf(it.fix) }
        edits.forEach { edit ->
            edit.newName?.let { name = it }
            edit.moves.forEach { move ->
                val moving = move.moving()
                lines -= moving.toSet()
                lines.addAll(lines.indexOf(move.next).also { check(it >= 0) } + if (move.isBelow) 1 else 0, moving)
            }
            edit.emptied.forEach { delete(it, mustBeEmpty = true) }
            edit.maybeEmptied.forEach { delete(it, mustBeEmpty = false) }
        }
    }

    private fun delete(region: Markers, mustBeEmpty: Boolean) {
        if (region.start !in lines) return
        val isEmpty = linesOf(region).all { it.text.isMarker() }
        check(isEmpty || !mustBeEmpty) { "not empty: ${region.start.text}\n$this" }
        if (isEmpty) lines -= setOf(region.start, region.end)
    }

    private fun editOf(fix: String): Edit {
        RENAME.find(fix)?.let { return Edit(newName = it.groupValues[1]) }
        val steps = fix.replace(DELETE, "").replace(DELETE_LAST, "").removePrefix("move ").split(Regex(", and (?!delete)"))
            .map { checkNotNull(STEP.matchEntire(it)) { "'$it' in $fix" } }
        return Edit(
            moves = steps.map { moveOf(it, fix) },
            emptied = DELETE.find(fix)?.let { regionsIn(it.groupValues[1]) }.orEmpty(),
            maybeEmptied = DELETE_LAST.find(fix)?.let { regionsIn(it.groupValues[1]) }.orEmpty(),
        )
    }

    private fun moveOf(step: MatchResult, fix: String): Move {
        val (what, from, side, to, _) = step.destructured
        val parts = ITEM.findAll(what).map { item ->
            val (thing, one, more) = item.destructured
            if (thing.isRegion()) {
                val region = regionNamed(thing)
                val staying = THING.findAll(one + more).map { lineOf(it.value) }.toSet()
                val markers = markersStaying(region, staying);
                { partOf(region, staying + markers) }
            } else {
                val line = lineOf(thing);
                { listOf(line) }
            }
        }.toList()
        if (from.isNotEmpty()) check(parts.flatMap { it() }.all { it in linesOf(regionNamed(from)) }) { fix }
        val isBelow = side == "below"
        val next = if (to.isRegion()) regionNamed(to).let { if (isBelow) it.end else it.start } else lineOf(to)
        return Move({ parts.flatMap { it() } }, isBelow, next)
    }

    private fun regionsIn(names: String): List<Markers> = THING.findAll(names).map { regionNamed(it.value) }.toList()

    private fun partOf(region: Markers, staying: Set<Line>): List<Line> =
        if (region.start in lines) linesOf(region) - staying else emptyList()

    /** The markers of the regions inside, when everything they hold stays. */
    private fun markersStaying(region: Markers, staying: Set<Line>): List<Line> {
        val inside = linesOf(region)
        return regions().filter { it.start in inside && it.start != region.start }
            .filter { inner -> linesOf(inner).filterNot { it.text.isMarker() }.all { it in staying } }.flatMap { listOf(it.start, it.end) }
    }

    private fun linesOf(region: Markers) = lines.subList(lines.indexOf(region.start), lines.indexOf(region.end) + 1).toList()

    private fun regions(): List<Markers> {
        val open = ArrayDeque<Line>()
        return lines.mapNotNull { line ->
            if (line.text.startsWith("// region")) open.addLast(line)
            if (line.text == "// endregion") Markers(open.removeLast(), line) else null
        }
    }

    private fun regionNamed(name: String): Markers {
        val (level, label, first) = checkNotNull(REGION.matchEntire(name)) { name }.destructured
        val named = regions().filter { it.start.text == "// region $label" }
        val twins = named.filter { region ->
            val around = named.count { it.start != region.start && region.start in linesOf(it) }
            val inside = named.count { it.start != region.start && it.start in linesOf(region) }
            level == when {
                around > 0 -> "inner "
                inside > 0 -> "outer "
                else -> ""
            }
        }
        if (first.isEmpty()) return twins.single()
        return twins.single { region ->
            val inside = linesOf(region).filterNot { it.text.isMarker() }
            (inside.find { "fun " in it.text.substringBefore('{') } ?: inside.firstOrNull()) == lineOf(first)
        }
    }

    private fun lineOf(name: String): Line {
        val label = name.trim('`').substringBefore('(')
        val parameter = name.substringAfter('(', "").substringBefore(')')
        val pattern = when {
            '(' !in name -> "(class|interface|object|val|typealias) $label\\b.*"
            parameter.isEmpty() -> "fun $label\\(.*"
            else -> "fun $label\\(p: $parameter\\).*"
        }
        // An empty parameter list in a name means either no parameters or no overloads.
        val found = lines.filter { Regex("^(@\\w+ )?(private |internal |data |enum |sealed )*$pattern").matches(it.text) }
        return found.singleOrNull() ?: found.single { "fun $label()" in it.text }
    }

    private fun String.isRegion() = REGION.matches(this)

    private fun String.isMarker() = startsWith("//")

    private companion object {
        const val REGION_NAME = "the (?:outer |inner )?region `[^`]+`(?: that starts with `[^`]+`)?"
        const val LIST = "(?:(?:$REGION_NAME|`[^`]+`)(?:, | and )?)+"
        val RENAME = Regex("^rename the file to `(\\w+)\\.kt`")
        val REGION = Regex("the (outer |inner )?region `([^`]+)`(?: that starts with (`[^`]+`))?")
        val THING = Regex("$REGION_NAME|`[^`]+`")
        val DELETE = Regex(", and delete ($LIST), which (?:is|are) then empty")
        val DELETE_LAST = Regex(", and delete ($LIST) when nothing is left in (?:it|them)")
        val ITEM = Regex("($REGION_NAME|`[^`]+`)(?: without ($LIST)| \\(without ($LIST)\\))?")
        const val SOURCE = " out of ($REGION_NAME),"
        const val TARGET = "(?:directly )?(above|below) ($REGION_NAME|`[^`]+`)"
        val STEP = Regex("(.+?)(?:$SOURCE)? $TARGET( in this order)?")
    }
}
