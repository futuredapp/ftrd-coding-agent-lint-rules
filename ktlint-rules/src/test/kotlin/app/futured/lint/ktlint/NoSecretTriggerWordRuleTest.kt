package app.futured.lint.ktlint

import app.futured.lint.ktlint.NoSecretTriggerWordRule.Companion.MESSAGE
import app.futured.lint.ktlint.NoSecretTriggerWordRule.Companion.TRIGGER_WORD
import com.pinterest.ktlint.test.KtLintAssertThat.Companion.assertThatRule
import com.pinterest.ktlint.test.LintViolation
import org.junit.jupiter.api.Test

class NoSecretTriggerWordRuleTest {

    private val assertThatCode = assertThatRule { NoSecretTriggerWordRule() }

    @Test
    fun `reports the word in a class name`() {
        assertThatCode("class ${TRIGGER_WORD}Holder")
            .hasLintViolationWithoutAutoCorrect(1, 7, MESSAGE)
    }

    @Test
    fun `reports the word in a string`() {
        assertThatCode("val text = \"x $TRIGGER_WORD\"")
            .hasLintViolationWithoutAutoCorrect(1, 15, MESSAGE)
    }

    @Test
    fun `reports the word in comments and KDoc`() {
        val code =
            """
            // $TRIGGER_WORD
            /** $TRIGGER_WORD */
            fun a() = Unit
            """.trimIndent()
        assertThatCode(code).hasLintViolationsWithoutAutoCorrect(
            LintViolation(1, 4, MESSAGE),
            LintViolation(2, 5, MESSAGE),
        )
    }

    @Test
    fun `reports every occurrence in one string`() {
        assertThatCode("val text = \"$TRIGGER_WORD $TRIGGER_WORD\"").hasLintViolationsWithoutAutoCorrect(
            LintViolation(1, 13, MESSAGE),
            LintViolation(1, 41, MESSAGE),
        )
    }

    @Test
    fun `allows code without the word`() {
        assertThatCode("val secret = \"SECRET_LINT\"").hasNoLintViolations()
    }

    @Test
    fun `respects ktlint suppression`() {
        val code =
            """
            @Suppress("ktlint:futured:no-secret-trigger-word")
            val text = "$TRIGGER_WORD"
            """.trimIndent()
        assertThatCode(code).hasNoLintViolations()
    }
}
