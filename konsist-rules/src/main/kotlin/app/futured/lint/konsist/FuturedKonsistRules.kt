package app.futured.lint.konsist

import com.lemonappdev.konsist.api.container.KoScope
import com.lemonappdev.konsist.api.verify.assertFalse

/**
 * Futured Konsist rules as plain functions over a scope, so tests can run them on fixture directories.
 * Each `testName` is the id used to suppress the rule: `@Suppress("konsist.<id>")`.
 */
object FuturedKonsistRules {

    const val NO_SECRET_TRIGGER_WORD = "no-secret-trigger-word"

    // Split in two so this file does not trigger the rule itself.
    const val TRIGGER_WORD = "SECRET_LINT_" + "TRIGGERING_WORD"

    /** Test rule that proves the Futured Konsist rules run: no Kotlin file may contain [TRIGGER_WORD]. */
    fun noSecretTriggerWord(scope: KoScope) {
        scope.files.assertFalse(testName = NO_SECRET_TRIGGER_WORD) { it.text.contains(TRIGGER_WORD) }
    }
}
