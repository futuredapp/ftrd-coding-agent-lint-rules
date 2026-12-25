package app.futured.lint.detekt

import dev.detekt.api.RuleSet
import dev.detekt.api.RuleSetId
import dev.detekt.api.RuleSetProvider

/**
 * Futured detekt rules. Their defaults live in `config/config.yml` inside this jar.
 * Disable one in the project detekt config with `futured: <Rule>: active: false`.
 */
class FuturedRuleSetProvider : RuleSetProvider {

    override val ruleSetId: RuleSetId = RuleSetId("futured")

    override fun instance(): RuleSet = RuleSet(
        ruleSetId,
        listOf(
            ::UseCaseShape,
            ::SuppressWithReason,
            ::ReturnCount,
            ::DecisionComplexMethod,
            ::ScreenNamePairing,
            ::ClassMemberOrder,
            ::InterfaceImplementationRegion,
            ::FileDeclarationOrder,
        ),
    )
}
