package app.futured.lint.konsist

import app.futured.lint.konsist.FuturedKonsistRules.TRIGGER_WORD
import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.core.exception.KoAssertionFailedException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File

/*
Fixtures are written to a temporary folder outside the repository.
Checked-in fixtures would contain the word and fail Konsist in any project nested in this repository, such as sample/.
 */
class NoSecretTriggerWordTest {

    @TempDir
    lateinit var dir: File

    private fun scopeOf(vararg files: Pair<String, String>) = run {
        files.forEach { (name, code) -> dir.resolve(name).writeText(code) }
        Konsist.scopeFromExternalDirectory(dir.absolutePath)
    }

    @Test
    fun `fails for every file that contains the word`() {
        val scope = scopeOf(
            "InClassName.kt" to "class ${TRIGGER_WORD}Holder\n",
            "InComment.kt" to "// $TRIGGER_WORD\nclass InComment\n",
            "InString.kt" to """val inString = "$TRIGGER_WORD"""",
            "Clean.kt" to "val clean = 1\n",
        )

        val error = assertThrows<KoAssertionFailedException> { FuturedKonsistRules.noSecretTriggerWord(scope) }

        assertThat(error.message)
            .contains(FuturedKonsistRules.NO_SECRET_TRIGGER_WORD, "3 times")
            .contains("InClassName.kt", "InComment.kt", "InString.kt")
            .doesNotContain("Clean.kt")
    }

    @Test
    fun `passes for files without the word`() {
        val scope = scopeOf("Clean.kt" to """val secret = "SECRET_LINT"""")

        assertDoesNotThrow { FuturedKonsistRules.noSecretTriggerWord(scope) }
    }
}
