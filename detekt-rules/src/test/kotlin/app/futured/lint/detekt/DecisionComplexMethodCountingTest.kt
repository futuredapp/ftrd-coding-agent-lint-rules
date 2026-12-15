package app.futured.lint.detekt

import com.intellij.psi.PsiErrorElement
import dev.detekt.api.Config
import dev.detekt.api.Rule
import dev.detekt.rules.complexity.CyclomaticComplexMethod
import dev.detekt.test.TestConfig
import dev.detekt.test.lint
import dev.detekt.test.utils.compileContentForTest
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

/** Checks the exact score of every function in each [CountingCase], for our rule and for the detekt rule it comes from. */
class DecisionComplexMethodCountingTest {

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    fun `our rule gives the expected score`(case: CountingCase) {
        assertThat(scores(::DecisionComplexMethod, OUR_SCORE, case.code)).describedAs("${case.why}\n${case.code}").isEqualTo(case.ours)
    }

    /** Documents each difference. When it fails after a detekt update, detekt changed the rule ours was copied from. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    fun `detekt's rule gives the score written next to ours`(case: CountingCase) {
        assertThat(scores(::CyclomaticComplexMethod, DETEKT_SCORE, case.code)).describedAs(case.code).isEqualTo(case.detekt)
    }

    /** A typo in a snippet would still give a score. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    fun `the snippet is valid Kotlin`(case: CountingCase) {
        assertThat(compileContentForTest(case.code).collectDescendantsOfType<PsiErrorElement>()).isEmpty()
    }

    /** With a limit of 0 every checked function is a finding, so the messages carry all scores. */
    private fun scores(rule: (Config) -> Rule, score: Regex, code: String): String =
        rule(TestConfig("allowedComplexity" to 0)).lint(code).joinToString { finding ->
            score.find(finding.message)?.destructured?.let { (name, complexity) -> "$name $complexity" } ?: finding.message
        }

    companion object {
        private val OUR_SCORE = Regex("""^(.+) has complexity (\d+),""")
        private val DETEKT_SCORE = Regex("""^The function (.+) appears to be too complex .*\(complexity: (\d+)\)""")

        @JvmStatic
        fun cases() = listOf(
            BASE_AND_PLAIN_CONTROL_FLOW_CASES,
            BOOLEAN_OPERATORS_CASES,
            JUMPS_CASES,
            WHEN_WITH_A_SUBJECT_CASES,
            WHEN_GUARDS_CASES,
            WHEN_WITHOUT_A_SUBJECT_CASES,
            ELVIS_CASES,
            SAFE_CALLS_AND_SCOPE_FUNCTIONS_CASES,
            LOOP_CALLS_CASES,
            NESTED_FUNCTIONS_AND_CLASSES_CASES,
            SIGNATURES_AND_OTHER_DECLARATIONS_CASES,
            COMBINATIONS_CASES,
            THE_LIMIT_CASES,
        ).flatten()
    }
}
