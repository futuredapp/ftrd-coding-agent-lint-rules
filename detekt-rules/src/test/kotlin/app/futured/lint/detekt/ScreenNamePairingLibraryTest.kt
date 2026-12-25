package app.futured.lint.detekt

import app.futured.lint.detekt.library.GiftScreen
import dev.detekt.test.utils.KotlinEnvironmentContainer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.nio.file.Path

/** The contract comes compiled from another module, as for the screens of an Android app over a shared module. */
class ScreenNamePairingLibraryTest {

    private val environment = KotlinEnvironmentContainer(
        javaSourceRoots = emptyList(),
        jvmClasspathRoots = listOf(GiftScreen::class, Unit::class).map { Path.of(it.java.protectionDomain.codeSource.location.toURI()) },
    )

    @ParameterizedTest
    @CsvSource(
        "GiftScreen, PresentScreenUi, 1",
        "GiftScreen, GiftScreenUi, 0",
        // Its preview is an object, which says nothing about the contract.
        "OfferScreen, DealScreenUi, 1",
        // Objects implement these two, in the package and in the interface: they list destinations.
        "PanelScreen, SidePanelScreenUi, 0",
        "MenuScreen, SideMenuScreenUi, 0",
    )
    fun `checks the entry point of a compiled contract`(contract: String, entryPoint: String, findings: Int) {
        val code = """
            import androidx.compose.runtime.Composable
            import app.futured.lint.detekt.library.$contract

            @Composable fun $entryPoint(screen: $contract) = Unit
        """

        assertThat(lintScreenNames(code, environment = environment)).hasSize(findings)
    }

    @Test
    fun `stays silent for a component of a compiled contract, whose module can hold others`() {
        val code = "class PresentComponent : app.futured.lint.detekt.library.GiftScreen"

        assertThat(lintScreenNames(code, environment = environment)).isEmpty()
    }
}
