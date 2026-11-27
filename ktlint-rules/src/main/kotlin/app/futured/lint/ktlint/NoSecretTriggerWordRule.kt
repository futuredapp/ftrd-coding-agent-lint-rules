package app.futured.lint.ktlint

import com.pinterest.ktlint.rule.engine.core.api.AutocorrectDecision
import com.pinterest.ktlint.rule.engine.core.api.Rule
import com.pinterest.ktlint.rule.engine.core.api.RuleAutocorrectApproveHandler
import com.pinterest.ktlint.rule.engine.core.api.RuleId
import org.jetbrains.kotlin.com.intellij.lang.ASTNode

/**
 * Test rule that proves the Futured ktlint rules run.
 * It reports [TRIGGER_WORD] wherever it appears: names, strings, comments and KDoc.
 */
class NoSecretTriggerWordRule :
    Rule(
        ruleId = RuleId("${FuturedRuleSetProvider.RULE_SET_ID}:no-secret-trigger-word"),
        about = About(
            maintainer = "Futured",
            repositoryUrl = "https://github.com/futuredapp/ftrd-coding-agent-lint-rules",
            issueTrackerUrl = "https://github.com/futuredapp/ftrd-coding-agent-lint-rules/issues",
        ),
    ),
    RuleAutocorrectApproveHandler {

    override fun beforeVisitChildNodes(
        node: ASTNode,
        emit: (offset: Int, errorMessage: String, canBeAutoCorrected: Boolean) -> AutocorrectDecision,
    ) {
        // Only leaves hold text of their own, so each occurrence is reported once.
        if (node.firstChildNode != null) return
        val text = node.text
        var index = text.indexOf(TRIGGER_WORD)
        while (index >= 0) {
            emit(node.startOffset + index, MESSAGE, false)
            index = text.indexOf(TRIGGER_WORD, index + TRIGGER_WORD.length)
        }
    }

    companion object {
        // Split in two so this file does not trigger the rule itself.
        const val TRIGGER_WORD = "SECRET_LINT_" + "TRIGGERING_WORD"
        const val MESSAGE = "Remove $TRIGGER_WORD. It only exists to prove the Futured lint rules run."
    }
}
