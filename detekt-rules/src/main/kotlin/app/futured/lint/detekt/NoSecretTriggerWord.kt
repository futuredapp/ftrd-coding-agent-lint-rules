package app.futured.lint.detekt

import io.gitlab.arturbosch.detekt.api.CodeSmell
import io.gitlab.arturbosch.detekt.api.Config
import io.gitlab.arturbosch.detekt.api.Debt
import io.gitlab.arturbosch.detekt.api.Entity
import io.gitlab.arturbosch.detekt.api.Issue
import io.gitlab.arturbosch.detekt.api.Rule
import io.gitlab.arturbosch.detekt.api.Severity
import org.jetbrains.kotlin.psi.KtFile

/**
 * Test rule that proves the Futured detekt rules run.
 * It reports [TRIGGER_WORD] wherever it appears in a file: names, strings, comments and KDoc.
 */
class NoSecretTriggerWord(config: Config = Config.empty) : Rule(config) {

    override val issue = Issue(
        id = "NoSecretTriggerWord",
        severity = Severity.Defect,
        description = MESSAGE,
        debt = Debt.FIVE_MINS,
    )

    override fun visitKtFile(file: KtFile) {
        super.visitKtFile(file)
        val text = file.text
        var index = text.indexOf(TRIGGER_WORD)
        while (index >= 0) {
            val element = file.findElementAt(index) ?: file
            report(CodeSmell(issue, Entity.from(element), MESSAGE))
            index = text.indexOf(TRIGGER_WORD, index + TRIGGER_WORD.length)
        }
    }

    companion object {
        // Split in two so this file does not trigger the rule itself.
        const val TRIGGER_WORD = "SECRET_LINT_" + "TRIGGERING_WORD"
        const val MESSAGE = "Remove $TRIGGER_WORD. It only exists to prove the Futured lint rules run."
    }
}
