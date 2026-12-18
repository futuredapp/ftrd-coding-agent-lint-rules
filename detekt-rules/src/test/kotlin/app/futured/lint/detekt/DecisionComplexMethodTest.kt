/*
 * Copied from https://github.com/detekt/detekt at tag v2.0.0-alpha.8:
 * - detekt-rules-complexity/src/test/kotlin/dev/detekt/rules/complexity/CyclomaticComplexMethodSpec.kt
 *
 * Copyright 2016-2017 Artur Bosch & Contributors
 * Licensed under the Apache License, Version 2.0, see detekt-rules/src/main/resources/META-INF/licenses/detekt/LICENSE.
 *
 * Changed by Futured: the package, the class names and ktlint formatting.
 * The expected complexities, limits and messages follow our way to count, and the cases for the options we dropped are gone.
 */
package app.futured.lint.detekt

import dev.detekt.api.Config
import dev.detekt.api.SourceLocation
import dev.detekt.test.TestConfig
import dev.detekt.test.assertj.assertThat
import dev.detekt.test.lint
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

private val defaultAllowedComplexity = "allowedComplexity" to 1

class DecisionComplexMethodTest {

    @Nested
    inner class `different complex constructs` {

        @Test
        fun `counts different loops`() {
            val findings = DecisionComplexMethod(TestConfig(defaultAllowedComplexity)).lint(
                """
                    fun test() {
                        for (i in 1..10) {}
                        while (true) {}
                        do {} while(true)
                        (1..10).forEach {}
                    }
                """.trimIndent(),
            )

            assertThat(findings).hasSize(1)
        }

        @Test
        fun `counts catch blocks`() {
            val findings = DecisionComplexMethod(TestConfig(defaultAllowedComplexity)).lint(
                """
                    fun test() {
                        try {} catch(e: IllegalArgumentException) {} catch(e: Exception) {} finally {}
                    }
                """.trimIndent(),
            )

            assertThat(findings).hasSize(1)
        }

        @Test
        fun `counts nested conditional statements`() {
            val findings = DecisionComplexMethod(TestConfig(defaultAllowedComplexity)).lint(
                """
                    fun test() {
                        try {
                            while (true) {
                                if (true) {
                                    when ("string") {
                                        "" -> println()
                                        else -> println()
                                    }
                                }
                            }
                        } finally {
                            // only catches count
                        }
                    }
                """.trimIndent(),
            )

            assertThat(findings).hasSize(1)
        }
    }

    @Nested
    inner class `nesting functions` {

        val code = """
            fun test() {
                for (i in 1..10) {}
                (1..10).forEach {}
            }
        """.trimIndent()

        @Test
        fun `counts three with nesting function 'forEach'`() {
            val config = TestConfig(defaultAllowedComplexity)
            assertExpectedComplexityValue(code, config, expectedValue = 3)
        }
    }

    @Nested
    inner class `several complex methods` {

        val code = """
            // reports 1
            fun complexMethodWithSingleWhen1(i: Int) =
                when (i) {
                    1 -> print("one")
                    2 -> print("two")
                    3 -> print("three")
                    else -> print(i)
                }

            // reports 1
            fun complexMethodWithSingleWhen2(i: Int) {
                when (i) {
                    1 -> print("one")
                    2 -> print("two")
                    3 -> print("three")
                    else -> print(i)
                }
            }

            // reports 1
            fun complexMethodWithSingleWhen3(i: Int): String {
                return when (i) {
                    1 -> "one"
                    2 -> "two"
                    3 -> "three"
                    else -> ""
                }
            }

            // reports 1
            fun complexMethodWithSingleWhen4(i: Int) = when (i) {
                1 -> "one"
                2 -> "two"
                3 -> "three"
                else -> ""
            }

            // reports 1
            fun complexMethodWith2Statements(i: Int) {
                when (i) {
                    1 -> print("one")
                    2 -> print("two")
                    3 -> print("three")
                    else -> print(i)
                }
                if (i == 1) {
                }
            }
        """.trimIndent()

        @Test
        fun `reports all complex methods`() {
            val config = TestConfig("allowedComplexity" to 1)
            val subject = DecisionComplexMethod(config)

            val findings = subject.lint(code)

            assertThat(findings).satisfiesExactlyInAnyOrder(
                { assertThat(it).hasStartSourceLocation(2, 5) },
                { assertThat(it).hasStartSourceLocation(11, 5) },
                { assertThat(it).hasStartSourceLocation(21, 5) },
                { assertThat(it).hasStartSourceLocation(31, 5) },
                { assertThat(it).hasStartSourceLocation(39, 5) },
            )
        }

        @Test
        fun `does not report function that has exactly the allowed complexity`() {
            val config = TestConfig("allowedComplexity" to 3)
            val subject = DecisionComplexMethod(config)

            val code = """
                fun complexMethodWith2Statements(i: Int) {
                    when (i) {
                        1 -> print("one")
                        2 -> print("two")
                        3 -> print("three")
                        else -> print(i)
                    }
                    if (i == 1) {
                    }
                }
            """.trimIndent()

            val findings = subject.lint(code)

            assertThat(findings).isEmpty()
        }

        @Test
        fun `does not trip for a reasonable amount of simple when entries`() {
            val subject = DecisionComplexMethod(Config.empty)
            val code = """
                fun f() {
                    val map = HashMap<Any, String>()
                    for ((key, value) in map) {
                        when (key) {
                            is Int -> print("int")
                            is String -> print("String")
                            is Float -> print("Float")
                            is Double -> print("Double")
                            is Byte -> print("Byte")
                            is Short -> print("Short")
                            is Long -> print("Long")
                            is Boolean -> print("Boolean")
                            else -> throw IllegalArgumentException("Unexpected type value")
                        }
                    }
                }
            """.trimIndent()

            val findings = subject.lint(code)
            assertThat(findings).isEmpty()
        }
    }

    @Nested
    inner class `function containing object literal with many overridden functions` {

        val code = """
            fun f(): List<Any> {
                return object : List<Any> {
                    override val size: Int get() = TODO("not implemented")

                    override fun contains(element: Any): Boolean {
                        TODO("not implemented")
                    }

                    override fun containsAll(elements: Collection<Any>): Boolean {
                        TODO("not implemented")
                    }

                    override fun get(index: Int): Any {
                        TODO("not implemented")
                    }

                    override fun indexOf(element: Any): Int {
                        TODO("not implemented")
                    }

                    override fun isEmpty(): Boolean {
                        TODO("not implemented")
                    }

                    override fun iterator(): Iterator<Any> {
                        TODO("not implemented")
                    }

                    override fun lastIndexOf(element: Any): Int {
                        TODO("not implemented")
                    }

                    override fun listIterator(): ListIterator<Any> {
                        TODO("not implemented")
                    }

                    override fun listIterator(index: Int): ListIterator<Any> {
                        TODO("not implemented")
                    }

                    override fun subList(fromIndex: Int, toIndex: Int): List<Any> {
                        TODO("not implemented")
                    }
                }
            }
        """.trimIndent()

        @Test
        fun `should not count these overridden functions to base functions complexity`() {
            assertThat(DecisionComplexMethod(Config.empty).lint(code)).isEmpty()
        }
    }
}

private fun assertExpectedComplexityValue(code: String, config: TestConfig, expectedValue: Int) {
    val findings = DecisionComplexMethod(config).lint(code)

    assertThat(findings).singleElement()
        .hasStartSourceLocation(SourceLocation(1, 5))
        .hasMessage(
            "test has complexity $expectedValue, the limit is 1: 2 loop, 1 for the function itself. " +
                "Why: every point is one more path to follow when reading and to cover with a test. " +
                "Fix: move a group of these decisions into a function with a telling name, " +
                "or turn conditions on one value into a `when (value)` table, whose plain arms cost 1 together.",
        )
}
