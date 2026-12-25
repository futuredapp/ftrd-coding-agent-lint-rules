package app.futured.lint.detekt

import dev.detekt.test.TestConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

/** The switches `checkComponents` and `checkEntryPoints`, alone and together. */
class ScreenNamePairingSwitchTest {

    @ParameterizedTest
    @CsvSource(
        "true, true, PaymentComponent PaymentScreenUi",
        "false, true, PaymentScreenUi",
        "true, false, PaymentComponent",
        "false, false, ''",
    )
    fun `reports only the kinds that are on`(components: Boolean, entryPoints: Boolean, reported: String) {
        val found = namesIn(
            "class PaymentComponent : CheckoutScreen",
            "@Composable fun PaymentScreenUi(screen: CheckoutScreen) = Unit",
            config = switches(components, entryPoints),
        )

        assertThat(found.joinToString(" ")).isEqualTo(reported)
    }

    @Test
    fun `checks both kinds without a config`() {
        assertThat(namesIn("class PaymentComponent : CheckoutScreen", "@Composable fun PaymentScreenUi(screen: CheckoutScreen) = Unit"))
            .containsExactly("PaymentComponent", "PaymentScreenUi")
    }

    @Test
    fun `counts the name of a component as taken when components are off`() {
        // With this suffix a component and an entry point can need the same name.
        val suffix = "entryPointSuffixes" to listOf("Component")
        val entryPoint = "@Composable fun PaymentComponent(screen: CheckoutScreen) = Unit"
        val owner = "class CheckoutComponent : CartScreen"

        assertThat(namesIn(entryPoint, owner, config = TestConfig(suffix))).containsExactly("PaymentComponent", "CheckoutComponent")
        assertThat(namesIn(entryPoint, owner, config = TestConfig(suffix, "checkComponents" to false))).isEmpty()
        assertThat(namesIn(entryPoint, config = TestConfig(suffix, "checkComponents" to false))).containsExactly("PaymentComponent")
    }

    @Test
    fun `counts the name of an entry point as taken when entry points are off`() {
        val suffix = "componentSuffixes" to listOf("ScreenUi")
        val component = "class PaymentComponent : CheckoutScreen"
        val owner = "@Composable fun CheckoutScreenUi(screen: CartScreen) = Unit"

        assertThat(namesIn(component, owner, config = TestConfig(suffix))).containsExactly("PaymentComponent", "CheckoutScreenUi")
        assertThat(namesIn(component, owner, config = TestConfig(suffix, "checkEntryPoints" to false))).isEmpty()
        assertThat(namesIn(component, config = TestConfig(suffix, "checkEntryPoints" to false))).containsExactly("PaymentComponent")
    }

    @Test
    fun `still moves two declarations of one kind that wait for each other when the other kind is off`() {
        val components = arrayOf("class CartComponent : CheckoutScreen", "class CheckoutComponent : CartScreen")
        val entryPoints = arrayOf(
            "@Composable fun CartScreenUi(screen: CheckoutScreen) = Unit",
            "@Composable fun CheckoutScreenUi(screen: CartScreen) = Unit",
        )

        assertThat(namesIn(*components, *entryPoints, config = switches(components = true, entryPoints = false)))
            .containsExactly("CartComponent", "CheckoutComponent")
        assertThat(namesIn(*components, *entryPoints, config = switches(components = false, entryPoints = true)))
            .containsExactly("CartScreenUi", "CheckoutScreenUi")
    }

    private fun switches(components: Boolean, entryPoints: Boolean) =
        TestConfig("checkComponents" to components, "checkEntryPoints" to entryPoints)

    /** The names the rule reports in [declarations], in their order. */
    private fun namesIn(vararg declarations: String, config: TestConfig = TestConfig()): List<String> = lintScreenNames(
        "package shop.checkout; import androidx.compose.runtime.Composable; " + declarations.joinToString("; "),
        "package shop.checkout; interface CheckoutScreen; interface CartScreen",
        config = config,
    ).map { it.entity.signature.substringBefore('(').substringBefore('$') }
}
