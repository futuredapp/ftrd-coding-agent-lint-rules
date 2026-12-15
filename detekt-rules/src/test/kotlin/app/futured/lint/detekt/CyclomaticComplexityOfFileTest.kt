/*
 * Copied from https://github.com/detekt/detekt at tag v2.0.0-alpha.8:
 * - detekt-report-complexity/src/test/kotlin/dev/detekt/report/complexity/CyclomaticComplexityVisitorSpec.kt
 * - detekt-report-complexity/src/test/kotlin/dev/detekt/report/complexity/ProjectCyclomaticComplexityProcessorSpec.kt
 * - detekt-report-complexity/src/test/kotlin/dev/detekt/report/complexity/package.kt
 *
 * Copyright 2016-2017 Artur Bosch & Contributors
 * Licensed under the Apache License, Version 2.0, see detekt-rules/src/main/resources/META-INF/licenses/detekt/LICENSE.
 *
 * Changed by Futured: the three files are one, the snippets are private, and ktlint formatting.
 * CyclomaticComplexityVisitor only stores the count for detekt's report, so it is not copied.
 * The tests add up the functions of a file themselves, and the expected complexities follow our way to count.
 */
package app.futured.lint.detekt

import dev.detekt.test.utils.compileContentForTest
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import org.junit.jupiter.api.Test

class CyclomaticComplexityOfFileTest {
    @Test
    fun complexityOfDefaultCaseIsOne() {
        val mcc = calcComplexity(default)

        assertThat(mcc).isEqualTo(0)
    }

    @Test
    fun complexityOfComplexAndNestedClass() {
        val mcc = calcComplexity(complexClass)

        assertThat(mcc).isEqualTo(30)
    }

    @Test
    fun counts() {
        val files = listOf(default, emptyEnum, emptyInterface, classWithFields, commentsClass, complexClass)

        assertThat(files.sumOf { calcComplexity(it) }).isEqualTo(31)
    }
}

private fun calcComplexity(content: String) = compileContentForTest(content).collectDescendantsOfType<KtNamedFunction>()
    .filter { it.hasOwnComplexity() }
    .sumOf { CyclomaticComplexity.calculate(it).complexity }

private val default = """
    package cases

    /**
     * A comment
     */
    @Suppress("Unused")
    class Default
""".trimIndent()

private val emptyEnum = """
    package empty

    @Suppress("Unused")
    enum class EmptyEnum
""".trimIndent()

private val emptyInterface = """
    package empty

    @Suppress("Unused")
    interface EmptyInterface
""".trimIndent()

private val classWithFields = """
    package fields

    @Suppress("unused")
    class ClassWithFields {

        private var x = 0
        val y = 0
    }
""".trimIndent()

private val commentsClass = """
    package comments

    @Suppress("Unused")
    class CommentsClass {

        /**
         * Doc comment
         *
         * @param args
         */
        fun x(args: String) { // comment total: 10
            /*
            comment
            */
            //Comment

            println(args)

            println("/* no comment */")
            println("// no comment //")
        }
    }
""".trimIndent()

private val complexClass = """
    package cases

    import org.jetbrains.kotlin.utils.sure

    @Suppress("unused")
    class ComplexClass {// McCabe: 44, LLOC: 20 + 20 + 4x4

        class NestedClass { //14
            fun complex() { //1 +
                try {//4
                    while (true) {
                        if (true) {
                            when ("string") {
                                "" -> println()
                                else -> println()
                            }
                        }
                    }
                } catch (ex: Exception) { //1 + 3
                    try {
                        println()
                    } catch (ex: Exception) {
                        while (true) {
                            if (false) {
                                println()
                            } else { // +1
                                println()
                            }
                        }
                    }
                } finally { // 3
                    try {
                        println()
                    } catch (ex: Exception) {
                        while (true) {
                            if (false) {
                                println()
                            } else { // +1
                                println()
                            }
                        }
                    }
                }
                (1..10).forEach {
                    //1
                    println()
                }
                for (i in 1..10) { //1
                    println()
                }
            }
        }

        fun complex() { //1 +
            try {//4
                while (true) {
                    if (true) {
                        when ("string") {
                            "" -> println()
                            else -> println()
                        }
                    }
                }
            } catch (ex: Exception) { //1 + 3
                try {
                    println()
                } catch (ex: Exception) {
                    while (true) {
                        if (false) {
                            println()
                        } else { // +1
                            println()
                        }
                    }
                }
            } finally { // 3
                try {
                    println()
                } catch (ex: Exception) {
                    while (true) {
                        if (false) {
                            println()
                        } else { // +1
                            println()
                        }
                    }
                }
            }
            (1..10).forEach {
                //1
                println()
            }
            for (i in 1..10) { //1
                println()
            }
        }

        fun manyClosures() {//4
            true.let {
                true.apply {
                    true.run {
                        true.sure {
                            ""
                        }
                    }
                }
            }
        }

        fun manyClosures2() {//4
            true.let {
                true.apply {
                    true.run {
                        true.sure {
                            ""
                        }
                    }
                }
            }
        }

        fun manyClosures3() {//4
            true.let {
                true.apply {
                    true.run {
                        true.sure {
                            ""
                        }
                    }
                }
            }
        }

        fun manyClosures4() {//4
            true.let {
                true.apply {
                    true.run {
                        true.sure {
                            ""
                        }
                    }
                }
            }
        }
    }
""".trimIndent()
