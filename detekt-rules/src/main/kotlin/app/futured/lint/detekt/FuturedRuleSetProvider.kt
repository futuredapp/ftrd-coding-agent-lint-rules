package app.futured.lint.detekt

import io.gitlab.arturbosch.detekt.api.Config
import io.gitlab.arturbosch.detekt.api.RuleSet
import io.gitlab.arturbosch.detekt.api.RuleSetProvider

/**
 * Futured detekt rules. Their defaults live in `config/config.yml` inside this jar.
 * Disable one in the project detekt config with `futured: <Rule>: active: false`.
 */
class FuturedRuleSetProvider : RuleSetProvider {

    override val ruleSetId: String = "futured"

    override fun instance(config: Config): RuleSet = RuleSet(
        ruleSetId,
        listOf(
            NoSecretTriggerWord(config),
        ),
    )
}
