package app.futured.lint.detekt

import dev.detekt.api.Config
import dev.detekt.test.TestConfig
import dev.detekt.test.assertj.assertThat
import dev.detekt.test.lint
import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test

class DecisionComplexMethodFindingTest {

    @Test
    fun `the message lists the points, highest count first, then says why and how to fix`() {
        val code = """
            fun sync(a: Int?, b: List<Int>, c: String?): Int {
                val d = a ?: 0
                c?.let { println(it) }
                for (x in b) if (x > 1 && x < 9 || x == 20) println(x)
                b.forEach { println(it) }
                try { println(d) } catch (e: IllegalStateException) { println(e) }
                when (d) {
                    1 -> return 1
                    2 -> if (b.isEmpty()) return 2
                    3 if b.size > 3 -> return 3
                }
                if (d > 5) println(d)
                return d
            }
        """.trimIndent()

        assertThat(DecisionComplexMethod(Config.empty).lint(code)).singleElement().hasMessage(
            "sync has complexity 15, the limit is 14: " +
                "4 if, 3 when, 2 loop, 1 &&, 1 ?.let, 1 ?:, 1 catch, 1 ||, 1 for the function itself. " +
                "Why: every point is one more path to follow when reading and to cover with a test. " +
                "Fix: move a group of these decisions into a function with a telling name, " +
                "or turn conditions on one value into a `when (value)` table, whose plain arms cost 1 together.",
        )
    }

    @Test
    fun `the message names every label the rule counts, with the real name of the scope function`() {
        val code = """
            fun all(a: String?) {
                a?.let { println(it) }
                a?.run { println(length) }
                a?.also { println(it) }
                a?.apply { println(length) }
                a?.use { println(it) }
                a?.forEach { println(it) }
            }
        """.trimIndent()

        Assertions.assertThat(points(code))
            .isEqualTo("1 ?.also, 1 ?.apply, 1 ?.let, 1 ?.run, 1 ?.use, 1 loop, 1 for the function itself")
    }

    @Test
    fun `a function without decisions lists only itself`() {
        Assertions.assertThat(points("fun empty() = Unit")).isEqualTo("1 for the function itself")
    }

    @Test
    fun `a function without a name is called the anonymous function`() {
        val findings = lintAll("val f = fun(a: Boolean) = if (a) 1 else 2")

        assertThat(findings).singleElement().hasStartSourceLocation(1, 9)
        Assertions.assertThat(findings.single().message).startsWith("The anonymous function has complexity 2, the limit is 0: 1 if, ")
    }

    @Test
    fun `the listed numbers add up to the complexity in every case`() {
        DecisionComplexMethodCountingTest.cases().forEach { case ->
            lintAll(case.code).forEach { finding ->
                val complexity = finding.message.substringAfter(" has complexity ").substringBefore(",").toInt()
                val listed = pointsOf(finding.message).split(", ").sumOf { it.substringBefore(" ").toInt() }

                Assertions.assertThat(listed).describedAs("${case.title}: ${finding.message}").isEqualTo(complexity)
            }
        }
    }

    @Test
    fun `14 passes and 15 fails by default`() {
        assertThat(DecisionComplexMethod(Config.empty).lint(functionWithIfs(13))).isEmpty()
        assertThat(DecisionComplexMethod(Config.empty).lint(functionWithIfs(14))).hasSize(1)
    }

    @Test
    fun `a project sets its own limit`() {
        val rule = DecisionComplexMethod(TestConfig("allowedComplexity" to 2))

        assertThat(rule.lint(functionWithIfs(1))).isEmpty()
        val findings = rule.lint(functionWithIfs(2))
        assertThat(findings).hasSize(1)
        Assertions.assertThat(findings.single().message).startsWith("limit has complexity 3, the limit is 2: 2 if, ")
    }

    @Test
    fun `config yml sets the same limit as the code`() {
        val rules = checkNotNull(javaClass.getResource("/config/config.yml")).readText()
        val limitInConfig = rules.substringAfter("DecisionComplexMethod:").substringAfter("allowedComplexity: ").substringBefore("\n")

        val limitInCode = DecisionComplexMethod(Config.empty).lint(functionWithIfs(100)).single().message
            .substringAfter("the limit is ").substringBefore(":")

        Assertions.assertThat(limitInConfig).isEqualTo(limitInCode)
    }

    @Test
    fun `the finding is at the name of the function, also for a method of an anonymous object`() {
        val code = """
            class Form {
                private fun submit() = object : Runnable {
                    override fun run() = Unit
                }
            }
        """.trimIndent()

        assertThat(lintAll(code)).satisfiesExactly(
            { assertThat(it).hasStartSourceLocation(2, 17).hasEndSourceLocation(2, 23) },
            { assertThat(it).hasStartSourceLocation(3, 22).hasEndSourceLocation(3, 25) },
        )
    }

    private fun lintAll(code: String) = DecisionComplexMethod(TestConfig("allowedComplexity" to 0)).lint(code)

    private fun points(code: String) = pointsOf(lintAll(code).single().message)

    private fun pointsOf(message: String) = message.substringAfter(", the limit is 0: ").substringBefore(". Why: ")

    private fun functionWithIfs(count: Int) = "fun limit(i: Int) {\n${"    if (i == 1) println(i)\n".repeat(count)}}"
}
