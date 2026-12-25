package app.futured.lint.ktlint

import com.pinterest.ktlint.ruleset.standard.rules.FilenameRule
import com.pinterest.ktlint.test.KtLintAssertThat.Companion.assertThatRule
import com.pinterest.ktlint.test.LintViolation
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/**
 * What ktlint's own `standard:filename` says about a file with one visible type and functions.
 * The detekt rule `FileDeclarationOrder` reports the name only where this one is silent, so nobody gets two findings for one name.
 * When a new version of ktlint fails here, `isNameUpToKtlint` in `FileOwner.kt` has to change too.
 */
class FilenameBorderTest {

    private val assertThatCode = assertThatRule { FilenameRule() }

    @ParameterizedTest
    @ValueSource(strings = ["fun createSearch(): Search = Search()", "fun Search.a() = 1", "fun all(): List<Search> = emptyList()"])
    fun `reports the name when each function has the class in its receiver or its declared return type`(function: String) {
        assertThatCode("class Search\n$function\n").asFileWithPath("/some/Helpers.kt").hasLintViolationsWithoutAutoCorrect(
            LintViolation(
                1,
                1,
                "File 'Helpers.kt' contains a single class, and possibly related top level declarations for that class. " +
                    "The file should be named after the class, 'Search.kt'",
            ),
        )
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "fun open(search: Search) = 1",
            "fun createSearch() = Search()",
            "fun Search.a() = 1\nfun open(x: List<Search>) = 1",
        ],
    )
    fun `is silent when another function has the class elsewhere in its signature`(functions: String) {
        assertThatCode("class Search\n$functions\n").asFileWithPath("/some/Helpers.kt").hasNoLintViolations()
    }

    @Test
    fun `is silent on an object with a function`() {
        assertThatCode("object Search\nfun a(): Search = Search\n").asFileWithPath("/some/Helpers.kt").hasNoLintViolations()
    }
}
