package app.futured.lint.detekt

import app.futured.lint.detekt.layout.withoutClasspath
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.kotlin.config.LanguageVersionSettingsImpl
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.random.Random

/**
 * Follows the printed fixes in random files, word for word, until the rule has no finding.
 * So a fix that leaves its own finding, empties a region or changes the order of the properties fails here.
 */
class FileFixTest {

    @ParameterizedTest
    @ValueSource(ints = [47, 48, 49])
    fun `following the printed fixes leaves no finding, loses no declaration and keeps the order of the properties`(seed: Int) {
        val random = Random(seed)
        val failures = List(FILES) {
            val file = FixedFile(randomFile(random), listOf("Main", "Search", "Ui", "Parts").random(random))
            runCatching { follow(file) }.exceptionOrNull()?.message
        }.filterNotNull()

        assertThat(failures.take(SHOWN)).describedAs("${failures.size} of $FILES files").isEmpty()
    }

    private fun follow(file: FixedFile) {
        val before = file.declarations
        val classFindings = classFindings(file)
        var hadOne = false
        var rounds = 0
        while (true) {
            val found = findings(file)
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

    private fun findings(file: FixedFile): List<FoundInFile> = withoutClasspath("$HEADER\n$file") {
        it.virtualFile.rename(null, "${file.name}.kt")
        FileDeclarationOrder().visitFile(it, LanguageVersionSettingsImpl.DEFAULT)
    }.map { FoundInFile(it.entity.signature, it.message) }

    private fun classFindings(file: FixedFile): Set<String> =
        withoutClasspath("$HEADER\n$file") { ClassMemberOrder().visitFile(it, LanguageVersionSettingsImpl.DEFAULT) }
            .map { it.message }.toSet()

    /** Random declarations, one on a line, in regions up to two deep. Names repeat, so there are overloads and equal regions. */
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
        )
        var number = 0
        val lines = mutableListOf<String>()

        fun declaration() {
            val id = number++
            val function = "fun ${listOf("load", "find", "help$id", "save$id").random(random)}(p: P$id) = 1"
            lines += when (random.nextInt(14)) {
                0, 1, 2, 3, 4 -> if (types.isEmpty()) function else types.removeAt(random.nextInt(types.size))
                5 -> "val v$id = 1"
                6 -> "typealias A$id = Int"
                7 -> "@Preview $function"
                8 -> "@Preview private $function"
                9 -> "internal $function"
                10, 11 -> "private $function"
                else -> function
            }
        }

        // Two regions that start at the same declaration have different names.
        fun region(outer: String?) {
            val name = (listOf("Work", "Work", "Save", "Main") - setOfNotNull(outer)).random(random)
            lines += "// region $name"
            repeat(random.nextInt(1, 5)) { if (outer == null && random.nextInt(4) == 0) region(name) else declaration() }
            lines += "// endregion"
        }
        repeat(random.nextInt(2, 8)) { if (random.nextInt(3) == 0) region(null) else declaration() }
        return lines
    }

    private companion object {
        const val FILES = 60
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
)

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

    private val lines = code.map { Line(it) }.toMutableList()
    var lastSignature: String? = null
        private set
    var lastFix: String? = null
        private set

    val declarations: List<String> get() = lines.map { it.text }.filterNot { it.isMarker() }

    override fun toString() = lines.joinToString("\n") { it.text }

    fun apply(found: FoundInFile) {
        val fix = found.message.substringAfter("Fix: ").removeSuffix(".").substringBefore(", or put it below")
        lastSignature = found.signature
        lastFix = "$fix, in $name.kt\n$this\n"
        RENAME.find(fix)?.let {
            name = it.groupValues[1]
            return
        }
        val emptied = DELETE.find(fix)?.let { match -> regionsIn(match.groupValues[1]) }.orEmpty()
        val steps = fix.replace(DELETE, "").removePrefix("move ").split(", and ")
            .map { checkNotNull(STEP.matchEntire(it)) { "'$it' in $fix" } }
        movesOf(steps, fix).forEach { (moving, side, next) ->
            lines -= moving.toSet()
            lines.addAll(lines.indexOf(next).also { check(it >= 0) } + if (side == "below") 1 else 0, moving)
        }
        emptied.forEach { region ->
            check(linesOf(region).all { it.text.isMarker() }) { "not empty: $fix\n$this" }
            lines -= setOf(region.start, region.end)
        }
    }

    /** What moves, on which side, and of which line. The names are those of the file before the first move. */
    private fun movesOf(steps: List<MatchResult>, fix: String): List<Triple<List<Line>, String, Line>> {
        var lastRegion: Markers? = null
        return steps.map { step ->
            val (what, without, from, side, to) = step.destructured
            val source = if (from == "that region") lastRegion else from.ifEmpty { null }?.let { regionNamed(it) }
            val target = if (to.startsWith("the region ")) regionNamed(to) else null
            if (target != null) lastRegion = target
            val moving = THING.findAll(what).map { it.value }.toList()
                .flatMap { if (it.startsWith("the region ")) partOf(regionNamed(it), without) else listOf(lineOf(it)) }
            source?.let { region -> check(moving.all { it in linesOf(region) }) { fix } }
            Triple(moving, side, target?.let { if (side == "below") it.end else it.start } ?: lineOf(to))
        }
    }

    private fun regionsIn(names: String): List<Markers> = THING.findAll(names).map { regionNamed(it.value) }.toList()

    /** A region inside goes with what it holds. */
    private fun partOf(region: Markers, without: String): List<Line> {
        val inside = linesOf(region)
        val staying = THING.findAll(without).map { lineOf(it.value) }.toSet()
        val markers = regions().filter { it.start in inside && it.start != region.start }
            .filter { inner -> linesOf(inner).filterNot { it.text.isMarker() }.all { it in staying } }.flatMap { listOf(it.start, it.end) }
        return inside - staying - markers.toSet()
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
        val (label, first) = checkNotNull(REGION.matchEntire(name)) { name }.destructured
        val twins = regions().filter { it.start.text == "// region $label" }
        if (first.isEmpty()) return twins.single()
        return twins.first { region ->
            val inside = linesOf(region).filterNot { it.text.isMarker() }
            (inside.find { "fun " in it.text.substringBefore('{') } ?: inside.firstOrNull()) == lineOf(first)
        }
    }

    private fun lineOf(name: String): Line {
        val label = name.trim('`').substringBefore('(')
        val parameter = name.substringAfter('(', "").substringBefore(')')
        val pattern = when {
            '(' !in name -> "(class|interface|val|typealias) $label\\b.*"
            parameter.isEmpty() -> "fun $label\\(.*"
            else -> "fun $label\\(p: $parameter\\).*"
        }
        // An empty parameter list in a name means either no parameters or no overloads.
        val found = lines.filter { Regex("^(@\\w+ )?(private |internal |data |enum |sealed )*$pattern").matches(it.text) }
        return found.singleOrNull() ?: found.single { "fun $label()" in it.text }
    }

    private fun String.isMarker() = startsWith("//")

    private companion object {
        const val REGION_NAME = "the region `[^`]+`(?: that starts with `[^`]+`)?"
        const val LIST = "(?:(?:$REGION_NAME|`[^`]+`)(?:, | and )?)+"
        val RENAME = Regex("^rename the file to `(\\w+)\\.kt`")
        val REGION = Regex("the region `([^`]+)`(?: that starts with (`[^`]+`))?")
        val THING = Regex("$REGION_NAME|`[^`]+`")
        val DELETE = Regex(", and delete (.+), which (?:is|are) then empty")
        const val SOURCE = " out of (that region|$REGION_NAME),"
        const val TARGET = "(?:directly )?(above|below) ($REGION_NAME|`[^`]+`)"
        val STEP = Regex("($LIST)(?: without ($LIST))?(?:$SOURCE)? $TARGET")
    }
}
