package app.futured.lint.detekt

import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import org.jetbrains.kotlin.psi.KtFile

/**
 * Test rule that proves the Futured detekt rules run.
 * It reports [TRIGGER_WORD] wherever it appears in a file: names, strings, comments and KDoc.
 */
class NoSecretTriggerWord(
    config: Config = Config.empty,
) : Rule(config, MESSAGE) {

    override fun visitKtFile(file: KtFile) {
        super.visitKtFile(file)
        val text = file.text
        var index = text.indexOf(TRIGGER_WORD)
        while (index >= 0) {
            val element = file.findElementAt(index) ?: file
            report(Finding(Entity.from(element), MESSAGE))
            index = text.indexOf(TRIGGER_WORD, index + TRIGGER_WORD.length)
        }
    }

    companion object {
        // Split in two so this file does not trigger the rule itself.
        const val TRIGGER_WORD = "SECRET_LINT_" + "TRIGGERING_WORD"
        const val MESSAGE = "Remove $TRIGGER_WORD. It only exists to prove the Futured lint rules run."
    }
}
