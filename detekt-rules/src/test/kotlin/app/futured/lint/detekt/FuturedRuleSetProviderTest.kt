package app.futured.lint.detekt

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
        assertThat(ruleSet.rules.keys.map { it.value }).containsExactlyInAnyOrder("UseCaseShape", "SuppressWithReason", "ReturnCount")
        assertThat(ruleSet.rules.keys).allMatch { config.subConfig(it.value).valueOrNull<Boolean>("active") == true }
    }

    @Test
    fun `keeps the suppressions of detekt's ReturnCount working`() {
        val aliases = config.subConfig("ReturnCount").valueOrNull<List<String>>(Config.ALIASES_KEY)

        assertThat(aliases).containsExactlyInAnyOrder("style", "style:ReturnCount", "style.ReturnCount")
    }

    @Test
    fun `allows two returns, guard clauses aside`() {
        assertThat(returnCount(branches = 1)).isEmpty()
        assertThat(returnCount(branches = 2)).hasSize(1)
    }

    /** Findings in a function with two guard clauses, a `when` with [branches] returns and a last return. */
    private fun returnCount(branches: Int): List<String> {
        val code = """
            fun f(number: Int?): Int {
                val known = number ?: return 0
                if (known < 0) return 0
                when (known) {
                    ${(1..branches).joinToString("\n") { "$it -> return $it" }}
                }
                return 9
            }
        """.trimIndent()
        val rule = ruleSet.rules.getValue(RuleName("ReturnCount"))(config.subConfig("ReturnCount"))
        return rule.lint(code).map { it.message }
    }
}
