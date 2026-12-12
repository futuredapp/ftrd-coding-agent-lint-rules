package app.futured.lint.konsist

import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.core.exception.KoAssertionFailedException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File

class ScreenHasComponentTest {

    @TempDir
    lateinit var dir: File

    private fun scopeOf(vararg files: Pair<String, String>) = run {
        files.forEach { (path, code) -> dir.resolve(path).apply { parentFile.mkdirs() }.writeText(code) }
        Konsist.scopeFromExternalDirectory(dir.absolutePath)
    }

    private fun screen(pkg: String, name: String) =
        """
        package $pkg

        interface $name {
            interface Actions
        }
        """.trimIndent()

    // The parents go on their own lines, as in the KMP template, after a base class with constructor arguments.
    private fun component(pkg: String, name: String, parents: String) =
        """
        package $pkg

        internal class $name(
            private val id: String,
        ) : BaseComponent(id),
            $parents
        """.trimIndent()

    @Test
    fun `passes when a Component in the same package implements the Screen`() {
        val scope = scopeOf(
            "first/FirstScreen.kt" to screen("app.feature.ui.first", "FirstScreen"),
            "first/FirstComponent.kt" to component("app.feature.ui.first", "FirstComponent", "FirstScreen, FirstScreen.Actions"),
        )

        assertDoesNotThrow { FuturedKonsistRules.screenHasComponent(scope) }
    }

    @Test
    fun `passes when several Components share one Screen`() {
        val scope = scopeOf(
            "picker/PickerScreen.kt" to screen("app.feature.ui.picker", "PickerScreen"),
            "picker/FruitPickerComponent.kt" to component("app.feature.ui.picker", "FruitPickerComponent", "PickerScreen"),
            "picker/VegetablePickerComponent.kt" to component("app.feature.ui.picker", "VegetablePickerComponent", "PickerScreen"),
        )

        assertDoesNotThrow { FuturedKonsistRules.screenHasComponent(scope) }
    }

    @Test
    fun `passes when the Component names the Screen by its fully qualified name`() {
        val scope = scopeOf(
            "first/FirstScreen.kt" to screen("app.feature.ui.first", "FirstScreen"),
            "first/FirstComponent.kt" to component("app.feature.ui.first", "FirstComponent", "app.feature.ui.first.FirstScreen"),
        )

        assertDoesNotThrow { FuturedKonsistRules.screenHasComponent(scope) }
    }

    @Test
    fun `ignores Screen interfaces outside ui packages and projects without screens`() {
        val scope = scopeOf(
            "analytics/TrackableScreen.kt" to screen("app.analytics", "TrackableScreen"),
            "Greeting.kt" to "class Greeting",
        )

        assertDoesNotThrow { FuturedKonsistRules.screenHasComponent(scope) }
    }

    @Test
    fun `fails for a Screen without a Component, and for one implemented in another package`() {
        val scope = scopeOf(
            "lonely/LonelyScreen.kt" to screen("app.feature.ui.lonely", "LonelyScreen"),
            "moved/MovedScreen.kt" to screen("app.feature.ui.moved", "MovedScreen"),
            "other/MovedComponent.kt" to component("app.feature.ui.other", "MovedComponent", "app.feature.ui.moved.MovedScreen"),
            "named/NamedScreen.kt" to screen("app.feature.ui.named", "NamedScreen"),
            "named/NamedPresenter.kt" to component("app.feature.ui.named", "NamedPresenter", "NamedScreen"),
            "first/FirstScreen.kt" to screen("app.feature.ui.first", "FirstScreen"),
            "first/FirstComponent.kt" to component("app.feature.ui.first", "FirstComponent", "FirstScreen"),
        )

        val error = assertThrows<KoAssertionFailedException> { FuturedKonsistRules.screenHasComponent(scope) }

        assertThat(error.message)
            .contains(FuturedKonsistRules.SCREEN_HAS_COMPONENT, "LonelyScreen", "MovedScreen", "NamedScreen")
            .contains("Add a class named *Component in the same package")
            .doesNotContain("FirstScreen")
    }
}
