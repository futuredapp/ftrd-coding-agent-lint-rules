package app.futured.lint.konsist

import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.api.container.KoScope
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

/**
 * Futured architecture tests. A project runs them by extending this class in a test source set:
 * `class ArchitectureTest : FuturedArchitectureTests()`.
 * To switch one test off, override it with both `@Test` and `@Disabled("reason")`.
 * Without `@Test` JUnit drops the override silently, and Gradle fails when no tests remain.
 */
abstract class FuturedArchitectureTests {

    /** The code the tests check. Defaults to every Kotlin file in the project. */
    protected open val scope: KoScope get() = Konsist.scopeFromProject()

    @Test
    @DisplayName(FuturedKonsistRules.NO_SECRET_TRIGGER_WORD)
    open fun noSecretTriggerWord() = FuturedKonsistRules.noSecretTriggerWord(scope)

    @Test
    @DisplayName(FuturedKonsistRules.SCREEN_HAS_COMPONENT)
    open fun screenHasComponent() = FuturedKonsistRules.screenHasComponent(scope)
}
