package app.futured.lint.detekt

import dev.detekt.test.TestConfig
import dev.detekt.test.lint
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource

/** What Futured changed in detekt's `ReturnCount`. What stayed the same is in [ReturnCountSpec]. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ReturnCountEarlyReturnTest {

    @ParameterizedTest(name = "{0}")
    @MethodSource("earlyIfs", "earlyElvises", "earlyReturnsInLoops")
    fun `does not count an early return`(case: Case) {
        assertThat(countsOfF(case.body, excludeGuardClauses = true)).describedAs(case.body).containsOnly(1)
        assertThat(countsOfF(case.body, excludeGuardClauses = false)).describedAs(case.body).containsOnly(case.returns + 1)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("returnsInBranches", "nestedReturns", "returnsInLambdas")
    fun `counts every other return`(case: Case) {
        assertThat(countsOfF(case.body, excludeGuardClauses = true)).describedAs(case.body).containsOnly(case.returns + 1)
        assertThat(countsOfF(case.body, excludeGuardClauses = false)).describedAs(case.body).containsOnly(case.returns + 1)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("mixedReturns")
    fun `judges each return by itself`(case: Case) {
        assertThat(countsOfF(case.body, excludeGuardClauses = true)).describedAs(case.body).containsOnly(case.counted + 1)
        assertThat(countsOfF(case.body, excludeGuardClauses = false)).describedAs(case.body).containsOnly(case.returns + 1)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("returnsOfOthers")
    fun `does not count a return that leaves something else`(case: Case) {
        assertThat(countsOfF(case.body, excludeGuardClauses = true)).describedAs(case.body).containsOnly(1)
        assertThat(countsOfF(case.body, excludeGuardClauses = false)).describedAs(case.body).containsOnly(case.returns + 1)
    }

    @Test
    fun `reports only above the limit`() {
        val code = """
            fun f(number: Int): Int {
                if (number == 0) return 0
                when (number) {
                    1 -> return 1
                    2 -> return 2
                }
                return 3
            }
        """.trimIndent()

        assertThat(lint(code, "max" to 3, "excludeGuardClauses" to true)).isEmpty()
        assertThat(lint(code, "max" to 2, "excludeGuardClauses" to true)).hasSize(1)
        assertThat(lint(code, "max" to 4, "excludeGuardClauses" to false)).isEmpty()
        assertThat(lint(code, "max" to 3, "excludeGuardClauses" to false)).hasSize(1)
    }

    @Test
    fun `says what is wrong, why and how to fix it`() {
        val code = function("when (number) { 1 -> return 1; 2 -> return 2 }")

        val counted = lint(code, "excludeGuardClauses" to false).single()
        val excluded = lint(code, "excludeGuardClauses" to true).single()

        assertThat(counted).startsWith("Function f has 3 return statements which exceeds the limit of 2. Why: ").contains(" Fix: ")
        assertThat(counted).doesNotContain("early return")
        assertThat(excluded).startsWith(counted).contains("early return")
    }

    @Test
    fun `counts the returns of a nested function for that function only`() {
        val code = """
            fun outer(flag: Boolean): Int {
                fun local(number: Int): Int {
                    log()
                    if (number == 0) return 0
                    when (number) {
                        1 -> return 1
                    }
                    return 2
                }
                val anonymous = fun(number: Int): Int {
                    log()
                    if (number == 0) return 0
                    return 1
                }
                val member = object {
                    fun member(number: Int?): Int {
                        log()
                        return number ?: return 0
                    }
                }
                if (flag) {
                    fun inIf(): Int = 1
                    return local(inIf())
                }
                return anonymous(member.member(1))
            }
        """.trimIndent()

        assertThat(counts(code, excludeGuardClauses = true))
            .containsAllEntriesOf(mapOf("outer" to 1, "local" to 2, "null" to 1, "member" to 1, "inIf" to 0))
        assertThat(counts(code, excludeGuardClauses = false))
            .containsAllEntriesOf(mapOf("outer" to 2, "local" to 3, "null" to 2, "member" to 2, "inIf" to 0))
    }

    @Test
    fun `counts a labelled return from a lambda only when asked to, also in the shape of an early return`() {
        val code = function("numbers.forEach { if (it == 1) return@forEach; log() }")

        assertThat(counts(code, "excludeGuardClauses" to true)).containsEntry("f", 1)
        assertThat(counts(code, "excludeGuardClauses" to true, "excludeReturnFromLambda" to false)).containsEntry("f", 2)
        assertThat(counts(code, "excludeGuardClauses" to true, "excludeReturnFromLambda" to false, "excludeLabeled" to true))
            .containsEntry("f", 1)
    }

    @Test
    fun `never counts a function with an expression body`() {
        val code = "fun f(number: Int?): Int = run { if (number == 1) return 1; number ?: return 2 }"

        assertThat(counts(code, excludeGuardClauses = true)).containsEntry("f", 0)
        assertThat(counts(code, excludeGuardClauses = false)).containsEntry("f", 0)
    }

    /** An IDE plugin runs the rule while the code is being written. */
    @ParameterizedTest
    @ValueSource(
        strings = [
            "if (flag)",
            "if (flag) {",
            "if (flag) { return",
            "if (flag) return 1 else",
            "use(number ?: )",
            "val x = number ?:",
            "val x = ?: return 1",
            "for (x in",
            "for (x in numbers) return",
            "while (",
            "do { if (flag) return 1",
            "when (number) { 1 -> return",
            "return return return 1",
            "label@",
            "} return 1",
        ],
    )
    fun `accepts unfinished code`(body: String) {
        listOf(true, false).forEach { excludeGuardClauses ->
            val rule = ReturnCount(TestConfig("excludeGuardClauses" to excludeGuardClauses, "max" to 1))

            assertThatCode {
                rule.lint("fun f(flag: Boolean, number: Int?): Int {\nlog()\n$body", compile = false)
            }.doesNotThrowAnyException()
        }
    }

    private fun earlyIfs() = listOf(
        Case("if without braces", 1, "if (flag) return 1"),
        Case("if with braces", 1, "if (flag) { return 1 }"),
        Case("if that works first", 1, "if (flag) { log(); use(number); return 1 }"),
        Case("if with a return in parentheses", 1, "if (flag) (return 1)"),
        Case("annotated if", 1, "@Suppress() if (flag) return 1"),
        Case("labelled if", 1, "label@ if (flag) return 1"),
        Case("annotated and labelled if", 1, "@Suppress() label@ if (flag) return 1"),
        Case("if with an annotated return", 1, "if (flag) { log(); @Suppress() return 1 }"),
        Case("if with a labelled return", 1, "if (flag) { log(); label@ return 1 }"),
        Case("if with a return that names the function", 1, "if (flag) return@f 1"),
        Case("if with a labelled block", 1, "if (flag) label@ { return 1 }"),
        Case("if with an annotated block", 1, "if (flag) @Suppress() { log(); return 1 }"),
        Case("if that returns a when", 1, "if (flag) { return when (number) { 1 -> 5; else -> 6 } }"),
        Case("several ifs", 3, "if (flag) return 1; log(); if (number == 2) return 2; use(number); if (number == 3) { return 3 }"),
    )

    private fun earlyElvises() = listOf(
        Case("elvis in a val", 1, "val x = number ?: return 1; use(x)"),
        Case("elvis in an annotated val", 1, "@Suppress() val x = number ?: return 1; use(x)"),
        Case("elvis in a destructuring", 1, "val (x, y) = numbers.ifEmpty { null } ?: return 1; use(x to y)"),
        Case("elvis in an assignment", 1, "counter = number ?: return 1"),
        Case("elvis in a nested argument", 1, "use(listOf(1, number ?: return 1))"),
        Case("elvis in a string", 1, """use("${'$'}{number ?: return 1}")"""),
        Case("elvis in an index", 1, "use(numbers[number ?: return 1])"),
        Case("elvis inside a chain", 1, "(number ?: return 1).toString().also { log() }"),
        Case("elvis as a statement", 1, "number?.toString()?.trim() ?: return 1"),
        Case("elvis as an annotated statement", 1, "@Suppress() use(number ?: return 1)"),
        Case("elvis as a labelled statement", 1, "label@ use(number ?: return 1)"),
        Case("elvis with a return in parentheses", 1, "use(number ?: (return 1))"),
        Case("elvis with an annotated return", 1, "use(number ?: @Suppress() return 1)"),
        Case("elvis with a labelled return", 1, "use(number ?: label@ return 1)"),
        Case("elvis with a return that names the function", 1, "use(number ?: return@f 1)"),
        Case("elvis after elvis", 1, "use(number ?: numbers.first() ?: return 1)"),
        Case("elvis in the fallback of an elvis", 1, "use(number ?: maxOf(1, numbers.first() ?: return 1))"),
        Case("elvis after an operator", 1, "use(flag && (number ?: return 1) == 1)"),
        Case("elvis in an if condition", 1, "if ((number ?: return 1) == 1) log() else log()"),
        Case("elvis in a when subject", 1, "when (number ?: return 1) { 1 -> log() }"),
        Case("elvis in a when subject with a val", 1, "when (val x = number ?: return 1) { 1 -> use(x) }"),
        Case("several elvises", 3, "use(number ?: return 1); log(); use((numbers.first() ?: return 2) to (number ?: return 3))"),
    )

    private fun earlyReturnsInLoops() = listOf(
        Case("for", 2, "for (x in numbers) { log(); if (x == 1) return 1; use(x ?: return 2) }"),
        Case("while", 2, "while (flag) { log(); if (number == 1) { log(); return 1 }; use(number ?: return 2) }"),
        Case("do while", 2, "do { log(); if (number == 1) return 1; use(number ?: return 2) } while (flag)"),
        Case("for without braces, if", 1, "for (x in numbers) if (x == 1) return 1"),
        Case("for without braces, elvis", 1, "for (x in numbers) use(x ?: return 1)"),
        Case("while without braces", 1, "while (flag) if (number == 1) return 1"),
        Case("do while without braces", 1, "do if (number == 1) return 1 while (flag)"),
        Case("labelled loop", 1, "loop@ for (x in numbers) { if (x == 1) return 1; if (x == 2) continue@loop }"),
        Case("annotated loop", 1, "@Suppress() for (x in numbers) { if (x == 1) return 1 }"),
        Case("loop with a labelled block", 2, "for (x in numbers) label@ { if (x == 1) return 1; use(x ?: return 2) }"),
        Case("loop with an annotated block", 2, "while (flag) @Suppress() { if (number == 1) return 1; use(number ?: return 2) }"),
        Case("annotated if in a loop", 1, "for (x in numbers) { log(); @Suppress() if (x == 1) return 1 }"),
        Case("elvis in a for range", 1, "for (x in rows.first() ?: return 1) use(x)"),
        Case("elvis in a while condition", 1, "while ((number ?: return 1) == 1) log()"),
        Case("elvis in a do while condition", 1, "do log() while ((number ?: return 1) == 1)"),
        Case("elvis in the range of a nested loop", 1, "for (row in rows) { for (x in row ?: return 1) use(x) }"),
    )

    private fun returnsInBranches() = listOf(
        Case("return that does not end the if", 1, "if (flag) { return 1; log() }"),
        Case("return as the condition of an if", 1, "if (return 1) log()"),
        Case("if with an else", 1, "if (flag) return 1 else log()"),
        Case("if with an empty else", 1, "if (flag) return 1 else { }"),
        Case("return in an else", 1, "if (flag) log() else return 1"),
        Case("else if", 2, "if (flag) return 1 else if (number == 2) return 2"),
        Case("if with an else in a val", 1, "val x = if (flag) return 1 else 3; use(x)"),
        Case("if with an else in a loop", 1, "for (x in numbers) { if (x == 1) return 1 else log() }"),
        Case("return on the left of an elvis", 1, "use((if (flag) return 1 else number) ?: 2)"),
        Case("return as the left side of an elvis", 1, "use((return 1) ?: 2)"),
        Case("return as the right side of another operator", 1, "use(flag && return 1)"),
        Case("if on the right of an elvis", 1, "use(number ?: if (flag) return 1 else 3)"),
        Case("elvis in an else if condition", 1, "if (flag) log() else if ((number ?: return 1) == 1) log()"),
        Case("elvis in an else", 1, "if (flag) log() else use(number ?: return 1)"),
        Case("elvis in the value of an if", 1, "use(if (flag) number ?: return 1 else 2)"),
        Case("when", 2, "when (number) { 1 -> return 1; 2 -> return 2 }"),
        Case("when in a val", 2, "val x = when (number) { 1 -> return 1; 2 -> return 2; else -> 3 }; use(x)"),
        Case("when with an if", 1, "when (number) { 1 -> if (flag) return 1 }"),
        Case("elvis in a when branch", 1, "when { flag -> use(number ?: return 1) }"),
        Case("elvis in a when branch with braces", 1, "when { flag -> { use(number ?: return 1) } }"),
        Case("elvis in a when condition", 1, "when { (number ?: return 1) == 1 -> log() }"),
        Case("elvis in a when else", 1, "val x = when { flag -> 1; else -> number ?: return 1 }; use(x)"),
        Case("try with an if", 1, "try { if (flag) return 1 } finally { log() }"),
        Case("try in a val", 2, "val x = try { number ?: return 1 } catch (_: Exception) { return 2 }; use(x)"),
        Case("if in a catch", 1, "try { log() } catch (_: Exception) { if (flag) return 1 }"),
        Case("if in a finally", 1, "try { log() } finally { if (flag) return 1 }"),
    )

    private fun nestedReturns() = listOf(
        Case("if in an if", 1, "if (flag) { if (number == 1) return 1 }"),
        Case("if in an if without braces", 1, "if (flag) if (number == 1) return 1"),
        Case("elvis in an if", 1, "if (flag) { use(number ?: return 1) }"),
        Case("elvis in an if without braces", 1, "if (flag) use(number ?: return 1)"),
        Case("loop in an if", 1, "if (flag) { for (x in numbers) { if (x == 1) return 1 } }"),
        Case("if in an if in a loop", 1, "for (x in numbers) { if (flag) { if (x == 1) return 1 } }"),
        Case("return directly in a loop", 1, "while (flag) { log(); return 1 }"),
        Case("return directly in a loop without braces", 1, "while (flag) return 1"),
        Case("nested loops", 2, "for (row in rows) { for (x in row.orEmpty()) { if (x == 1) return 1; use(x ?: return 2) } }"),
        Case("nested loops without braces", 1, "for (row in rows) for (x in row.orEmpty()) if (x == 1) return 1"),
        Case("nested while and do while", 2, "while (flag) { do { if (number == 1) return 1; use(number ?: return 2) } while (flag) }"),
    )

    private fun returnsInLambdas() = listOf(
        Case("let", 1, "number?.let { return it }"),
        Case("let in a val", 1, "val x = number?.let { return it }; use(x)"),
        Case("elvis with a run", 1, "val x = number ?: run { log(); return 1 }; use(x)"),
        Case("early returns in an inline lambda", 2, "numbers.forEach { if (it == 1) return 1; use(it ?: return 2) }"),
        Case("loop in a lambda", 1, "run { for (x in numbers) { if (x == 1) return 1 } }"),
    )

    /** Only [Case.counted] of the returns count. */
    private fun mixedReturns() = listOf(
        Case("return in an if that ends in a return", 2, "if (flag) { if (number == 1) return 1; return 2 }", counted = 1),
        Case("elvis in an if that ends in a return", 2, "if (flag) { use(number ?: return 1); return 2 }", counted = 1),
        Case("if that returns an elvis", 2, "if (flag) { return number ?: return 1 }", counted = 1),
        Case("when in an if that ends in a return", 2, "if (flag) { when (number) { 1 -> return 1 }; return 2 }", counted = 1),
        Case("elvis in the condition of an if with an else", 2, "if ((number ?: return 1) == 1) return 2 else log()", counted = 1),
        Case("elvis in the subject of a when", 2, "when (number ?: return 1) { 1 -> return 2 }", counted = 1),
        Case("when after an elvis in a loop", 2, "for (x in numbers) { use(x ?: return 1); when (x) { 1 -> return 2 } }", counted = 1),
        Case("elvis after a when in a loop", 2, "for (x in numbers) { when (x) { 1 -> return 1 }; use(x ?: return 2) }", counted = 1),
    )

    private fun returnsOfOthers() = listOf(
        Case("accessor of a local object", 1, "val x = object { val y: Int get() { if (flag) log(); return 2 } }; use(x.y)"),
        Case("setter of a local object", 1, "val x = object { var y = 1; set(value) { when { flag -> return }; field = value } }; x.y = 2"),
        Case("constructor of a local class", 1, "class X { constructor(y: Int) { when (y) { 1 -> return }; log() } }\nuse(X(1))"),
        Case("accessor in a lambda", 1, "run { val x = object { val y: Int get() { return 2 } }; use(x.y) }"),
    )

    /** The count of `f` with [body] as its first statements and after another statement, which must not matter. */
    private fun countsOfF(body: String, excludeGuardClauses: Boolean): List<Int> =
        listOf(body, "log()\n$body").map { counts(function(it), excludeGuardClauses).getValue("f") }

    private fun function(body: String): String = """
        fun f(flag: Boolean, number: Int?, numbers: List<Int?>, rows: List<List<Int?>?>): Int {
            $body
            return 0
        }
    """.trimIndent()

    private fun counts(code: String, excludeGuardClauses: Boolean): Map<String, Int> =
        counts(code, "excludeGuardClauses" to excludeGuardClauses)

    /** The count of each function, which the rule prints for every function when the limit is below 0. */
    private fun counts(code: String, vararg config: Pair<String, Any>): Map<String, Int> =
        lint(code, "max" to -1, *config)
            .mapNotNull { Regex("""Function (\w+) has (\d+) return""").find(it) }
            .associate { it.groupValues[1] to it.groupValues[2].toInt() }

    private fun lint(code: String, vararg config: Pair<String, Any>): List<String> =
        ReturnCount(TestConfig(*config)).lint("$code\n$HELPERS").map { it.message }

    /** [returns] is the number of `return`s in [body], without the last one of the function. [counted] of them count. */
    data class Case(
        val name: String,
        val returns: Int,
        val body: String,
        val counted: Int = returns,
    ) {
        override fun toString() = name
    }

    private companion object {
        val HELPERS = """
            var counter = 0
            fun log() = Unit
            fun use(value: Any?) = println(value)
        """.trimIndent()
    }
}
