package app.futured.lint.detekt

import dev.detekt.test.assertj.assertThat
import dev.detekt.test.lint
import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test

class SuppressWithReasonTest {

    private val rule = SuppressWithReason()

    @Test
    fun `allows a suppression with a reason on the line above`() {
        val code = """
            class Mapper {
                // reason: HTTP status codes come from the API as plain ints
                @Suppress("MagicNumber")
                fun isRedirect(code: Int) = code in 300..399

                    // reason: the indentation of the comment does not matter
                @Suppress("ktlint:standard:max-line-length", "konsist.screen-has-component")
                val text = ""
            }
        """.trimIndent()

        assertThat(rule.lint(code)).isEmpty()
    }

    @Test
    fun `allows a reason at the end of the line and a file suppression with a reason`() {
        val code = """
            // reason: generated code
            @file:Suppress("UNUSED_PARAMETER")

            @Suppress("MagicNumber") // reason: the timeout is a product decision
            fun timeout(seconds: Int) = seconds * 60
        """.trimIndent()

        assertThat(rule.lint(code)).isEmpty()
    }

    @Test
    fun `allows a reason above the other annotations and modifiers of the declaration`() {
        val code = """
            // reason: a Composable layout is one long function
            @Composable
            @Suppress("LongMethod")
            fun Screen() = Unit

            // reason: the mapper keeps the API's names
            @Deprecated("Use the new mapper")
            @Suppress("FunctionNaming")
            private fun Legacy_mapper() = Unit
        """.trimIndent()

        assertThat(rule.lint(code)).isEmpty()
    }

    @Test
    fun `reports a suppression after other annotations when the reason is missing`() {
        val code = """
            // Shows the screen.
            @Composable
            @Suppress("LongMethod")
            fun Screen() = Unit
        """.trimIndent()

        assertThat(rule.lint(code)).hasSize(1)
    }

    @Test
    fun `ignores other annotations`() {
        val code = """
            @Deprecated("Use the new mapper")
            @JvmName("legacy")
            fun legacy() = Unit
        """.trimIndent()

        assertThat(rule.lint(code)).isEmpty()
    }

    @Test
    fun `reports a suppression without a reason`() {
        val code = """
            @Suppress("MagicNumber")
            fun timeout(seconds: Int) = seconds * 60
        """.trimIndent()

        val findings = rule.lint(code)

        assertThat(findings).hasSize(1)
        assertThat(findings.single()).hasStartSourceLocation(1, 1)
        Assertions.assertThat(findings.single().message).startsWith("@Suppress(\"MagicNumber\") has no reason.")
    }

    @Test
    fun `reports SuppressWarnings, a file suppression and a suppression inside a function`() {
        val code = """
            @file:Suppress("UNUSED_PARAMETER")

            @SuppressWarnings("unchecked")
            fun cast(value: Any) {
                @Suppress("UNCHECKED_CAST")
                val list = value as List<String>
            }
        """.trimIndent()

        assertThat(rule.lint(code)).hasSize(3)
    }

    @Test
    fun `reports a suppression whose reason is not directly above or is empty`() {
        val code = """
            // reason: a blank line separates this comment from the annotation

            @Suppress("MagicNumber")
            fun timeout(seconds: Int) = seconds * 60

            // reason:
            @Suppress("MagicNumber")
            fun delay(seconds: Int) = seconds * 60

            // The reason is somewhere else.
            @Suppress("MagicNumber")
            fun retry(seconds: Int) = seconds * 60
        """.trimIndent()

        assertThat(rule.lint(code)).hasSize(3)
    }

    @Test
    fun `reports a reason that is not in a comment`() {
        val code = """
            @Suppress("MagicNumber") val reason: Int = 42
        """.trimIndent()

        assertThat(rule.lint(code)).hasSize(1)
    }
}
