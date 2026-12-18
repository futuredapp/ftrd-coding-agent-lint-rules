package app.futured.lint.detekt

import dev.detekt.api.Config
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import dev.detekt.rules.complexity.CyclomaticComplexMethod
import dev.detekt.test.TestConfig
import dev.detekt.test.lint
import dev.detekt.test.utils.compileContentForTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import dev.detekt.metrics.CyclomaticComplexity as DetektCyclomaticComplexity

/**
 * Proves that [DecisionComplexMethod] and [CyclomaticComplexity] are faithful copies:
 * detekt's own rule and counter run on the same code with the same options, and the results must be equal.
 * Delete or replace this test when the copy starts to count differently on purpose.
 */
class DetektParityTest {

    @ParameterizedTest(name = "{0}")
    @MethodSource("snippets")
    fun `the rule reports the same as detekt with every combination of options`(snippet: Snippet) {
        optionCombinations().forEach { options ->
            // 0 makes every function a finding, so the message carries its count.
            val config = TestConfig(*options.toTypedArray(), "allowedComplexity" to 0)

            assertThat(DecisionComplexMethod(config).report(snippet.code))
                .describedAs("${snippet.name} with $options")
                .isEqualTo(CyclomaticComplexMethod(config).report(snippet.code))
        }
    }

    /** The rule counts one function at a time; detekt also counts a whole file, with the code outside functions. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("snippets")
    fun `the counter returns the same as detekt for the whole file`(snippet: Snippet) {
        val file = compileContentForTest(snippet.code)

        assertThat(CyclomaticComplexity.calculate(file)).isEqualTo(DetektCyclomaticComplexity.calculate(file))
    }

    /** Without this, the parity tests would also pass when both rules report nothing. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("snippets")
    fun `the rule reports every snippet with the expected count`(snippet: Snippet) {
        val findings = DecisionComplexMethod(TestConfig("allowedComplexity" to 0)).lint(snippet.code)

        assertThat(findings.map { it.message.substringAfter("(complexity: ").substringBefore(")").toInt() })
            .isEqualTo(snippet.counts)
    }

    @Test
    fun `every option changes the result of a snippet`() {
        val default = snippets().map { DecisionComplexMethod(TestConfig("allowedComplexity" to 0)).report(it.code) }

        (OPTIONS.map { it to true } + ("nestingFunctions" to listOf("repeat"))).forEach { option ->
            val changed = snippets().map { DecisionComplexMethod(TestConfig(option, "allowedComplexity" to 0)).report(it.code) }

            assertThat(changed).describedAs("$option").isNotEqualTo(default)
        }
    }

    @Test
    fun `the default limit is the same`() {
        val atTheLimit = functionWithIfs(13)
        val overTheLimit = functionWithIfs(14)

        listOf(DecisionComplexMethod(Config.empty), CyclomaticComplexMethod(Config.empty)).forEach { rule ->
            assertThat(rule.report(atTheLimit)).isEmpty()
            assertThat(rule.report(overTheLimit)).hasSize(1)
        }
        assertThat(DecisionComplexMethod(Config.empty).report(overTheLimit))
            .isEqualTo(CyclomaticComplexMethod(Config.empty).report(overTheLimit))
    }

    @Test
    fun `the description and the public defaults are the same`() {
        assertThat(DecisionComplexMethod(Config.empty).description).isEqualTo(CyclomaticComplexMethod(Config.empty).description)
        assertThat(DecisionComplexMethod.DEFAULT_NESTING_FUNCTIONS).isEqualTo(CyclomaticComplexMethod.DEFAULT_NESTING_FUNCTIONS)
        assertThat(CyclomaticComplexity.DEFAULT_NESTING_FUNCTIONS).isEqualTo(DetektCyclomaticComplexity.DEFAULT_NESTING_FUNCTIONS)
        assertThat(CyclomaticComplexity.CONDITIONALS).isEqualTo(DetektCyclomaticComplexity.CONDITIONALS)
    }

    private fun Rule.report(code: String): List<Pair<String, String>> = lint(code).map { it.toComparable() }

    private fun Finding.toComparable() = with(entity.location) { "$source $endSource $text ${entity.signature}" } to message

    private fun functionWithIfs(count: Int) = "fun limit(i: Int) {\n${"    if (i == 1) println(i)\n".repeat(count)}}"

    private fun optionCombinations(): List<List<Pair<String, Any>>> {
        val booleans = OPTIONS.fold(listOf(emptyList<Pair<String, Any>>())) { combinations, option ->
            combinations.flatMap { combination -> BOOLEANS.map { combination + (option to it) } }
        }
        return booleans + booleans.flatMap { options -> NESTING_FUNCTIONS.map { options + ("nestingFunctions" to it) } }
    }

    /** [counts] are the complexities of the reported functions with the default options. */
    class Snippet(
        val name: String,
        val counts: List<Int>,
        val code: String,
    ) {
        override fun toString() = name
    }

    companion object {
        private val BOOLEANS = listOf(false, true)
        private val OPTIONS = listOf(
            "ignoreSingleWhenExpression",
            "ignoreSimpleWhenEntries",
            "ignoreNestingFunctions",
            "ignoreLocalFunctions",
        )
        private val NESTING_FUNCTIONS = listOf(
            DecisionComplexMethod.DEFAULT_NESTING_FUNCTIONS,
            emptyList(),
            listOf("forEach"),
            listOf("repeat", "let"),
        )

        private val SNIPPETS = listOf(
            Snippet(
                "functions without decisions",
                listOf(1, 1, 1, 1),
                """
                    fun empty() {}
                    fun expression() = 1
                    interface Shape { fun area(): Int }
                    class Circle : Shape { override fun area() = 3 }
                """,
            ),
            Snippet(
                "if, else if and else, as a statement and as an expression",
                listOf(3, 2),
                """
                    fun statement(i: Int) {
                        if (i == 1) println(1) else if (i == 2) println(2) else println(3)
                    }
                    fun expression(flag: Boolean) = if (flag) 1 else 2
                """,
            ),
            Snippet(
                "boolean operators, infix and, not and elvis",
                listOf(4, 1, 3),
                """
                    fun operators(a: Boolean, b: Boolean) = a && b || !a && !b
                    fun infix(a: Boolean, b: Boolean) = a and b or a xor b
                    fun elvis(a: String?, b: String?) = a ?: b?.trim() ?: ""
                """,
            ),
            Snippet(
                "loops, break, continue and labels",
                listOf(4, 6),
                """
                    fun loops() {
                        for (i in 1..3) {}
                        while (true) {}
                        do {} while (true)
                    }
                    fun jumps(items: List<Int>) {
                        outer@ for (item in items) {
                            for (other in items) {
                                if (item == other) continue@outer
                                break
                            }
                        }
                    }
                """,
            ),
            Snippet(
                "try with catches, with finally only, and throw",
                listOf(3, 1, 1),
                """
                    fun catches() {
                        try { println() } catch (e: IllegalStateException) {} catch (e: Exception) {} finally {}
                    }
                    fun onlyFinally() {
                        try { println() } finally { println() }
                    }
                    fun fails(): Nothing = throw IllegalStateException()
                """,
            ),
            Snippet(
                "a single when, in every form",
                listOf(4, 3, 3, 3, 1),
                """
                    fun expressionBody(i: Int) = when (i) {
                        1, 2 -> "a"
                        in 3..9 -> { "b" }
                        else -> "c"
                    }
                    fun statement(i: Int) {
                        when (i) {
                            1 -> println(1)
                            else -> println(2)
                        }
                    }
                    fun returned(i: Int): String {
                        return when (i) {
                            1 -> { "a" }
                            else -> { "b" }
                        }
                    }
                    fun withoutSubject(i: Int) = when {
                        i == 1 -> "a"
                        else -> "b"
                    }
                    fun noEntries(i: Int) {
                        when (i) {}
                    }
                """,
            ),
            Snippet(
                "a when next to other code, nested and with a guard",
                listOf(4, 5, 6),
                """
                    fun nextToIf(i: Int) {
                        when (i) {
                            1 -> println(1)
                            else -> println(2)
                        }
                        if (i == 1) println()
                    }
                    fun nested(i: Int, j: Int) = when (i) {
                        1 -> when (j) {
                            1 -> { "a" }
                            else -> "b"
                        }
                        else -> "c"
                    }
                    fun assigned(a: Any): String {
                        val text = when (a) {
                            is String if a.length > 1 && a.length < 5 -> a
                            is Int -> { "int" }
                            else -> null
                        }
                        return text ?: ""
                    }
                """,
            ),
            Snippet(
                "every default nesting function with a lambda",
                listOf(10),
                """
                    fun all(text: String?) {
                        text.also { println(it) }
                        text.apply { println(this) }
                        listOf(text).forEach { println(it) }
                        text.isNotNull { println(it) }
                        text.ifNull { println() }
                        text?.let { println(it) }
                        run { println() }
                        reader().use { println(it) }
                        with(text) { println(this) }
                    }
                """,
            ),
            Snippet(
                "nesting functions without a lambda block, and other functions with one",
                listOf(1, 1, 3),
                """
                    fun references(items: List<Int>, block: () -> Unit) {
                        items.forEach(::println)
                        run(block)
                        items.let({ println(it) })
                    }
                    fun others(items: List<Int>) {
                        items.map { it + 1 }.filter { it > 1 }
                        repeat(3) { println(it) }
                    }
                    fun labelled(items: List<Int>) {
                        items.forEach { if (it == 1) return@forEach }
                    }
                """,
            ),
            Snippet(
                "local functions, nested in each other, and an anonymous function",
                listOf(5, 3),
                """
                    fun outer(flag: Boolean): Int {
                        fun local(i: Int): Int {
                            fun inner() = if (flag) 1 else 2
                            return inner() + i
                        }
                        return if (flag) local(1) else 2
                    }
                    fun anonymous(items: List<Int>) = items.filter(fun(item: Int): Boolean { return item > 1 && item < 5 })
                """,
            ),
            Snippet(
                "object literals with functions, properties and initializers",
                listOf(2, 2),
                """
                    fun listener(flag: Boolean): Runnable = object : Runnable {
                        val text = if (flag) "a" else "b"
                        override fun run() {
                            if (flag) println(text)
                        }
                    }
                    fun nested(flag: Boolean) {
                        val task = object : Runnable {
                            override fun run() = object : Runnable {
                                override fun run() { if (flag) println() }
                            }.run()
                        }
                        if (flag) task.run()
                    }
                """,
            ),
            Snippet(
                "class members, extensions, default arguments and code outside functions",
                listOf(2, 2, 2, 3),
                """
                    val topLevel = if (System.nanoTime() > 1) 1 else 2
                    class Holder(private val text: String?) {
                        val length: Int get() = text?.length ?: 0
                        init { if (text == null) println() }
                        constructor(i: Int) : this(if (i == 1) "a" else null)
                        fun member() = text ?: ""
                        companion object { fun create(text: String?) = Holder(text ?: "") }
                    }
                    fun String?.extension() = this ?: ""
                    suspend inline fun <reified T> generic(value: T, flag: Boolean = value != null && value is String) {
                        if (flag) println(value)
                    }
                """,
            ),
            Snippet(
                "everything nested in everything",
                listOf(11),
                """
                    fun nested(items: List<Int?>) {
                        for (item in items) {
                            while (item != null) {
                                try {
                                    item.let { value ->
                                        when {
                                            value > 1 && value < 5 -> { if (value == 3) break else continue }
                                            else -> println(value)
                                        }
                                    }
                                } catch (e: Exception) {
                                    println(e.message)
                                }
                            }
                        }
                    }
                """,
            ),
        ).map { Snippet(it.name, it.counts, it.code.trimIndent()) }

        @JvmStatic
        fun snippets() = SNIPPETS
    }
}
