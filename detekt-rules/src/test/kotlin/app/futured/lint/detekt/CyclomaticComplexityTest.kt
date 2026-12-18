/*
 * Copied from https://github.com/detekt/detekt at tag v2.0.0-alpha.8:
 * - detekt-metrics/src/test/kotlin/dev/detekt/metrics/CyclomaticComplexitySpec.kt
 *
 * Copyright 2016-2017 Artur Bosch & Contributors
 * Licensed under the Apache License, Version 2.0, see detekt-rules/src/main/resources/META-INF/licenses/detekt/LICENSE.
 *
 * Changed by Futured: the package, the class name and ktlint formatting.
 * The counter takes one function instead of a file, the expected complexities follow our way to count,
 * and the cases for the options we dropped are gone.
 */
package app.futured.lint.detekt

import dev.detekt.test.utils.compileContentForTest
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.psiUtil.getChildOfType
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class CyclomaticComplexityTest {

    val defaultFunctionComplexity = 1

    @Nested
    inner class `basic function expressions are tested` {

        @Test
        fun `counts for safe navigation`() {
            val code = compileContentForTest(
                """
                    fun test() = null as? String ?: ""
                """.trimIndent(),
            ).getFunctionByName("test")

            val actual = CyclomaticComplexity.calculate(code).complexity

            assertThat(actual).isEqualTo(defaultFunctionComplexity + 1)
        }

        @Test
        fun `counts 'and' and 'or' expressions`() {
            val code = compileContentForTest(
                """
                    fun test() = if (true || true && false) 1 else 0
                """.trimIndent(),
            ).getFunctionByName("test")

            val actual = CyclomaticComplexity.calculate(code).complexity

            assertThat(actual).isEqualTo(defaultFunctionComplexity + 3)
        }

        @Test
        fun `counts while, continue and break`() {
            val code = compileContentForTest(
                """
                    fun test(i: Int) {
                        var j = i
                        while(true) { // 1
                            if (j == 5) { // 1
                                continue
                            } else if (j == 2) { // 1
                                break
                            } else {
                                j += i
                            }
                        }
                        println("finished")
                    }
                """.trimIndent(),
            ).getFunctionByName("test")

            val actual = CyclomaticComplexity.calculate(code).complexity

            assertThat(actual).isEqualTo(defaultFunctionComplexity + 3)
        }
    }

    @Nested
    inner class `counts function calls used for nesting` {

        private val code = compileContentForTest(
            """
                fun test(i: Int) {
                    (1..10).forEach { println(it) }
                }
            """.trimIndent(),
        ).getFunctionByName("test")

        @Test
        fun `counts them by default`() {
            assertThat(
                CyclomaticComplexity.calculate(code).complexity,
            ).isEqualTo(defaultFunctionComplexity + 1)
        }
    }

    @Nested
    inner class `counts local functions` {
        private val code = compileContentForTest(
            """
                fun test(): String {
                    fun local(flag: boolean) = if (flag) "a" else "b"
                    return local(true)
                }
            """.trimIndent(),
        ).getFunctionByName("test")

        @Test
        fun `counts them by default`() {
            assertThat(
                CyclomaticComplexity.calculate(code).complexity,
            ).isEqualTo(defaultFunctionComplexity + 1)
        }
    }

    @Nested
    inner class `simple when branches` {

        @Test
        fun `counts simple when branches as 1 together`() {
            val function = compileContentForTest(
                """
                    fun test() {
                        when (System.currentTimeMillis()) {
                            0 -> println("Epoch!")
                            1 -> println("1 past epoch.")
                            else -> println("Meh")
                        }
                    }
                """.trimIndent(),
            ).getFunctionByName("test")

            val actual = CyclomaticComplexity.calculate(function).complexity

            assertThat(actual).isEqualTo(defaultFunctionComplexity + 1)
        }

        @Test
        fun `counts block when branches as 1 together`() {
            val function = compileContentForTest(
                """
                    fun test() {
                        when (System.currentTimeMillis()) {
                            0 -> {
                                println("Epoch!")
                            }
                            1 -> println("1 past epoch.")
                            else -> println("Meh")
                        }
                    }
                """.trimIndent(),
            ).getFunctionByName("test")

            val actual = CyclomaticComplexity.calculate(function).complexity

            assertThat(actual).isEqualTo(defaultFunctionComplexity + 1)
        }
    }
}

private fun KtElement.getFunctionByName(name: String): KtNamedFunction {
    val node = getChildOfType<KtNamedFunction>() ?: error("Expected node of type ${KtNamedFunction::class}")
    val identifier = node.nameAsName?.identifier

    require(identifier == name) {
        "Node should be $name, but was $identifier"
    }

    return node
}
