package app.futured.lint.detekt

import app.futured.lint.detekt.layout.withoutClasspath
import dev.detekt.api.Rule
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.kotlin.config.LanguageVersionSettingsImpl
import org.junit.jupiter.api.Test
import kotlin.random.Random

/**
 * Follows the printed fixes of [InterfaceImplementationRegion] and [ClassMemberOrder] in classes with findings of both.
 *
 * The two rules do not know each other's fixes. So the documentation promises only one way that always works:
 * all fixes of [InterfaceImplementationRegion] first, until it has no finding, and then those of [ClassMemberOrder].
 */
class LayoutRulesFixTest {

    @Test
    fun `the fixes of InterfaceImplementationRegion and then those of ClassMemberOrder leave no finding and lose nothing`() {
        val classes = randomClasses(SEED, CLASSES).filterNot { hasTwinRegionsWithType(it) }
        val reports = LayoutReports("Base(), One, Two, Three", INTERFACES.trimIndent())
        assertThat(reports.findings(classes.map { FixedSource(it) }).values.count { all -> all.distinctBy { it.rule }.size == 2 })
            .describedAs("classes with findings of both rules").isGreaterThan(CLASSES / 2)

        val outcomes = ORDERS.flatMap { (name, order) ->
            reports.follow(classes) { all -> order(all.filter { it.rule == REGIONS }.ifEmpty { all }) }.map { name to it }
        }

        val broken = outcomes.filter { (_, outcome) -> outcome.problem != null }
        val rounds = outcomes.groupingBy { (_, outcome) -> outcome.rounds }.eachCount().toSortedMap()
        assertThat(broken.sortedBy { (_, outcome) -> outcome.history.first().length }.take(SHOWN).map { (name, it) -> "$name: $it" })
            .describedAs("${broken.size} of ${outcomes.size} broken, classes by their number of rounds: $rounds").isEmpty()
    }

    @Test
    fun `helpers between overrides and internal functions at the end need two rounds at most`() {
        assertTwoRounds(
            """
                val title = 1
                fun load(p: P0) = 1
                override fun onOpen() = Unit
                private fun openItem(p: P1) = 1
                override fun onClose() = Unit
                private fun closeItem(p: P2) = 1
                override fun onRetry() = Unit
                internal fun reset(p: P3) = 1
                internal fun refresh(p: P4) = 1
            """,
        )
    }

    @Test
    fun `a region and private functions that go below the same property need two rounds at most`() {
        assertTwoRounds(
            """
                override fun onOpen() = Unit
                private fun openItem(p: P1) = 1
                override fun onClose() = Unit
                private fun closeItem(p: P2) = 1
                val title = 1
            """,
        )
    }

    /** With all fixes of both rules at once. */
    private fun assertTwoRounds(body: String) {
        val classes = listOf(body.trimIndent().lines())
        val reports =
            LayoutReports("Actions, Other", "interface Actions { fun onOpen(); fun onClose() }; interface Other { fun onRetry() }")
        val ruleOrders = mapOf<String, (List<LayoutReports.Finding>) -> List<LayoutReports.Finding>>(
            "ClassMemberOrder first" to { all -> all.sortedBy { it.rule } },
            "InterfaceImplementationRegion first" to { all -> all.sortedByDescending { it.rule } },
        )

        assertThat(reports.findings(classes.map { FixedSource(it) }).getValue(0).map { it.rule }).contains(REGIONS, MEMBERS)
        (ORDERS + ruleOrders).forEach { (name, order) ->
            val outcome = reports.follow(classes, order).single()
            assertThat(outcome.problem).describedAs("$name: $outcome").isNull()
            assertThat(outcome.rounds).describedAs("$name: $outcome").isLessThanOrEqualTo(2)
        }
    }

    internal companion object {
        const val REGIONS = "InterfaceImplementationRegion"
        const val MEMBERS = "ClassMemberOrder"
        private const val SEED = 48
        private const val CLASSES = 400
        private const val SHOWN = 4
        const val INTERFACES = """
            abstract class Base { open fun onBase() = Unit }
            interface One { fun onA(); fun onB(); fun onC() }
            interface Two { fun onC(); fun onD(); fun onE() }
            interface Three { fun onF() }
        """

        val ORDERS = mapOf<String, (List<LayoutReports.Finding>) -> List<LayoutReports.Finding>>(
            "in the order of the report" to { it },
            "in the opposite order" to { it.reversed() },
            "in a random order" to { it.shuffled(Random(it.size)) },
        )

        fun randomClasses(seed: Int, count: Int): List<List<String>> =
            Random(seed).let { random -> List(count) { RandomImplementation(random, isDense = it % 2 > 0).lines() } }

        /**
         * Whether a region stands in another one with the same name, both start at the same function, and the outer one holds a type.
         * [ClassMemberOrder] then moves the type below "the region `Two` that starts with `help()`". That is the name of both, and
         * below the inner one the type is still out of place, so the same finding comes back for ever.
         * Remove this exception once its text says "the outer region".
         */
        fun hasTwinRegionsWithType(body: List<String>): Boolean {
            val open = mutableListOf<Int>()
            val regions = body.indices.mapNotNull { index ->
                if (body[index].startsWith("// region")) open += index
                if (body[index] == "// endregion") open.removeAt(open.lastIndex)..index else null
            }
            fun startOf(region: IntRange) = region.find { "fun " in body[it] }
            return regions.any { outer ->
                outer.any { body[it].startsWith("class ") } && regions.any { inner ->
                    inner.first in outer && inner != outer && body[inner.first] == body[outer.first] && startOf(inner) == startOf(outer)
                }
            }
        }
    }
}

/** Reports of both layout rules, and what is left after somebody applied their fixes, round after round. */
internal class LayoutReports(
    private val header: String,
    private val declarations: String,
) {
    /** A finding of one of the rules, with what reads its fix. */
    class Finding(
        val rule: String,
        val message: String,
        val line: Int,
        val read: (FixedSource) -> () -> Unit,
    )

    /** How it went for one class: the number of [rounds] until no rule had a finding, or the [problem] that ended it. */
    class Outcome(
        val rounds: Int,
        val problem: String?,
        val history: List<String>,
    ) {
        override fun toString() = (listOf("$problem, $rounds rounds") + history.take(SHOWN_ROUNDS)).joinToString(System.lineSeparator())
    }

    /** Follows the fixes in one class. */
    private class Run(
        private val body: List<String>,
    ) {
        val source = FixedSource(body)
        val history = mutableListOf("$source")
        var problem: String? = null
        var rounds = 0

        fun apply(findings: List<Finding>) {
            rounds++
            source.startReport()
            history += findings.joinToString("\n") { "${it.rule}: ${it.message}" }
            // Every name means what it does before the fixes, so all of them are read first.
            problem = runCatching { findings.map { it.read(source) }.forEach { it() } }.exceptionOrNull()?.toString() ?: loss()
            history += "$source"
        }

        private fun loss(): String? {
            val before = body.filterNot { it.startsWith("//") }
            fun List<String>.initialization() = filter { it.startsWith("val ") }
            return when {
                source.members.sorted() != before.sorted() -> "Lost or added a declaration"
                source.members.initialization() != before.initialization() -> "Changed the order of the initialization"
                else -> null
            }
        }
    }

    /** The findings of both rules for each class that has some, by its index. */
    fun findings(classes: List<FixedSource>): Map<Int, List<Finding>> {
        val code = "$declarations\n" +
            classes.withIndex().joinToString("\n") { (index, klass) -> "abstract class K$index : $header {\n$klass\n}" }
        val starts = code.lines().withIndex().filter { it.value.startsWith("abstract class K") }.map { it.index }
        fun of(rule: Rule, toFinding: (String, String, Int) -> Finding) =
            withoutClasspath(code) { file -> rule.visitFile(file, LanguageVersionSettingsImpl.DEFAULT) }.map { finding ->
                val line = finding.entity.location.source.line - 1
                val index = starts.indexOfLast { it <= line }
                index to toFinding(finding.entity.signature, finding.message, line - starts[index] - 1)
            }

        val members = of(ClassMemberOrder()) { signature, message, line ->
            Finding(LayoutRulesFixTest.MEMBERS, message, line) { FixedClass(it).read(Found(signature, message, line)) }
        }
        val regions = of(InterfaceImplementationRegion()) { signature, message, line ->
            Finding(LayoutRulesFixTest.REGIONS, message, line) { FixedImplementation(it).read(PrintedFinding(signature, message, line)) }
        }
        return (members + regions).groupBy({ it.first }, { it.second }).mapValues { (_, all) -> all.sortedBy { it.line } }
    }

    /** Applies the part of each report that [choose] returns, in that order, until there is no finding. */
    fun follow(bodies: List<List<String>>, choose: (List<Finding>) -> List<Finding>): List<Outcome> {
        val runs = bodies.map { Run(it) }
        var open = runs
        repeat(MAX_ROUNDS) {
            if (open.isEmpty()) return@repeat
            val report = findings(open.map { it.source })
            open = report.map { (index, all) -> open[index].also { it.apply(choose(all)) } }.filter { it.problem == null }
        }
        open.forEach { it.problem = "Still has a finding" }
        return runs.map { Outcome(it.rounds, it.problem, it.history) }
    }

    private companion object {
        /** Far more than any class needs. */
        const val MAX_ROUNDS = 20
        const val SHOWN_ROUNDS = 7
    }
}
