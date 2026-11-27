package app.futured.lint.detekt

import app.futured.lint.detekt.NoSecretTriggerWord.Companion.TRIGGER_WORD
import io.gitlab.arturbosch.detekt.test.assertThat
import io.gitlab.arturbosch.detekt.test.lint
import org.junit.jupiter.api.Test

class NoSecretTriggerWordTest {

    @Test
    fun `reports the word in a class name`() {
        val findings = NoSecretTriggerWord().lint("class ${TRIGGER_WORD}Holder")
        assertThat(findings).hasSize(1)
        assertThat(findings).hasStartSourceLocation(1, 7)
    }

    @Test
    fun `reports the word in strings, comments and KDoc`() {
        val code = """
            // $TRIGGER_WORD
            /** $TRIGGER_WORD */
            val text = "$TRIGGER_WORD"
        """.trimIndent()
        assertThat(NoSecretTriggerWord().lint(code)).hasSize(3)
    }

    @Test
    fun `allows code without the word`() {
        assertThat(NoSecretTriggerWord().lint("val secret = \"SECRET_LINT\"")).isEmpty()
    }

    @Test
    fun `respects Suppress`() {
        val code = """
            @Suppress("NoSecretTriggerWord")
            val text = "$TRIGGER_WORD"
        """.trimIndent()
        assertThat(NoSecretTriggerWord().lint(code)).isEmpty()
    }
}
