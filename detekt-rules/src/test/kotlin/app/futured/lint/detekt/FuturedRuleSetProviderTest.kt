package app.futured.lint.detekt

import app.futured.lint.detekt.layout.UseCaseContracts
import dev.detekt.api.Config
import dev.detekt.api.RuleName
import dev.detekt.api.RuleSetProvider
import dev.detekt.api.valueOrNull
import dev.detekt.core.config.YamlConfig
import dev.detekt.test.lint
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.util.ServiceLoader

/** The rules as a project gets them: from the registered provider, with the `config/config.yml` in this jar. */
class FuturedRuleSetProviderTest {

    private val ruleSet = ServiceLoader.load(RuleSetProvider::class.java).filterIsInstance<FuturedRuleSetProvider>().single().instance()
    private val config = checkNotNull(javaClass.getResourceAsStream("/config/config.yml")).reader().use { YamlConfig.load(it) }
        .subConfig(ruleSet.id.value)

    @Test
    fun `switches every rule on`() {
        assertThat(config.valueOrNull<Boolean>("active")).isTrue()
        assertThat(ruleSet.rules.keys.map { it.value })
            .containsExactlyInAnyOrder(
                "UseCaseShape",
                "SuppressWithReason",
                "ReturnCount",
                "DecisionComplexMethod",
                "ScreenNamePairing",
                "ClassMemberOrder",
                "InterfaceImplementationRegion",
                "FileDeclarationOrder",
            )
        assertThat(ruleSet.rules.keys).allMatch { config.subConfig(it.value).valueOrNull<Boolean>("active") == true }
    }

    @Test
    fun `the layout rules skip the same files`() {
        val excludes = listOf("ClassMemberOrder", "FileDeclarationOrder").map { config.subConfig(it).valueOrNull<List<String>>("excludes") }

        assertThat(excludes.distinct()).singleElement().isNotNull()
    }

    @Test
    fun `sets the same use case contracts as the code`() {
        assertThat(config.valueOrNull<List<String>>(UseCaseContracts.KEY)).isEqualTo(UseCaseContracts.DEFAULT)
    }

    @Test
    fun `the layout rules check the same files`() {
        val excludes = listOf("ClassMemberOrder", "InterfaceImplementationRegion")
            .map { config.subConfig(it).valueOrNull<List<String>>(Config.EXCLUDES_KEY) }

        assertThat(excludes.first()).isNotEmpty()
        assertThat(excludes.distinct()).hasSize(1)
    }

    @Test
    fun `keeps the suppressions of detekt's ReturnCount working`() {
        val aliases = config.subConfig("ReturnCount").valueOrNull<List<String>>(Config.ALIASES_KEY)

        assertThat(aliases).containsExactlyInAnyOrder("style", "style:ReturnCount", "style.ReturnCount")
    }

    @Test
    fun `allows two returns, early returns aside`() {
        assertThat(returnCount(branches = 1)).isEmpty()
        assertThat(returnCount(branches = 2)).hasSize(1)
    }

    /** Findings in a function with a `when` with [branches] returns, two early returns and a last return. */
    private fun returnCount(branches: Int): List<String> {
        val code = """
            fun f(number: Int?): Int {
                when (number) {
                    ${(1..branches).joinToString("\n") { "$it -> return $it" }}
                }
                val known = number ?: return 0
                if (known < 0) return 0
                return 9
            }
        """.trimIndent()
        val rule = ruleSet.rules.getValue(RuleName("ReturnCount"))(config.subConfig("ReturnCount"))
        return rule.lint(code).map { it.message }
    }
}
