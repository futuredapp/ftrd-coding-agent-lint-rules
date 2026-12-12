package app.futured.lint.konsist

import com.lemonappdev.konsist.api.container.KoScope
import com.lemonappdev.konsist.api.declaration.KoClassDeclaration
import com.lemonappdev.konsist.api.declaration.KoInterfaceDeclaration
import com.lemonappdev.konsist.api.verify.assertFalse
import com.lemonappdev.konsist.api.verify.assertTrue

/**
 * Futured Konsist rules as plain functions over a scope, so tests can run them on fixture directories.
 * Each `testName` is the id used to suppress the rule: `@Suppress("konsist.<id>")`.
 */
object FuturedKonsistRules {

    const val NO_SECRET_TRIGGER_WORD = "no-secret-trigger-word"
    const val SCREEN_HAS_COMPONENT = "screen-has-component"

    // Split in two so this file does not trigger the rule itself.
    const val TRIGGER_WORD = "SECRET_LINT_" + "TRIGGERING_WORD"

    private const val SCREEN_SUFFIX = "Screen"
    private const val COMPONENT_SUFFIX = "Component"
    private const val UI_PACKAGE_SEGMENT = "ui"

    /** Test rule that proves the Futured Konsist rules run: no Kotlin file may contain [TRIGGER_WORD]. */
    fun noSecretTriggerWord(scope: KoScope) {
        scope.files.assertFalse(testName = NO_SECRET_TRIGGER_WORD) { it.text.contains(TRIGGER_WORD) }
    }

    /**
     * Every `*Screen` interface in a `ui` package is implemented by a `*Component` class in the same package,
     * as in the KMP template: `ui/first/FirstScreen.kt` and `ui/first/FirstComponent.kt`.
     * It catches a screen contract without its implementation, or with the implementation in another package.
     * A project without such interfaces passes.
     */
    fun screenHasComponent(scope: KoScope) {
        val components = scope.classes().filter { it.name.endsWith(COMPONENT_SUFFIX) }
        scope.interfaces()
            .filter { it.name.endsWith(SCREEN_SUFFIX) && it.isInUiPackage() }
            .assertTrue(
                testName = SCREEN_HAS_COMPONENT,
                additionalMessage = "Add a class named *$COMPONENT_SUFFIX in the same package that implements " +
                    "the $SCREEN_SUFFIX interface, or move the interface next to the $COMPONENT_SUFFIX that implements it.",
            ) { screen -> components.any { it.implementsInSamePackage(screen) } }
    }

    private fun KoInterfaceDeclaration.isInUiPackage() =
        packagee?.name?.split('.')?.contains(UI_PACKAGE_SEGMENT) == true

    // Konsist reads parents from the source text, so a fully qualified supertype keeps its package in the name.
    private fun KoClassDeclaration.implementsInSamePackage(screen: KoInterfaceDeclaration) =
        packagee?.name == screen.packagee?.name &&
            parents().any { it.name == screen.name || it.name.endsWith(".${screen.name}") }
}
