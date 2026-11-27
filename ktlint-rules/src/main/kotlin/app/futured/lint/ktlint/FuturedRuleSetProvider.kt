package app.futured.lint.ktlint

import com.pinterest.ktlint.cli.ruleset.core.api.RuleSetProviderV3
import com.pinterest.ktlint.rule.engine.core.api.RuleProvider
import com.pinterest.ktlint.rule.engine.core.api.RuleSetId

/**
 * Futured ktlint rules. Rule ids look like `futured:<rule>`.
 * Disable one in `.editorconfig` with `ktlint_futured_<rule> = disabled`.
 */
class FuturedRuleSetProvider : RuleSetProviderV3(RuleSetId(RULE_SET_ID)) {

    override fun getRuleProviders(): Set<RuleProvider> = setOf(
        RuleProvider { NoSecretTriggerWordRule() },
    )

    companion object {
        const val RULE_SET_ID = "futured"
    }
}
