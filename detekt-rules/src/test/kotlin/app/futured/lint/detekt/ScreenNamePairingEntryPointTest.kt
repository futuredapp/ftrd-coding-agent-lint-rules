package app.futured.lint.detekt

import dev.detekt.test.TestConfig
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/** The Android entry composable against the contract it takes. */
class ScreenNamePairingEntryPointTest {

    private val misnamed = file("@Composable fun PaymentScreenUi(screen: CheckoutScreen, modifier: Modifier = Modifier) = Unit")

    private fun file(vararg declarations: String) = """
        |package shop.android
        |
        |import androidx.compose.runtime.Composable
        |import androidx.compose.ui.Modifier
        |import androidx.compose.ui.tooling.preview.*
        |import shop.checkout.CheckoutScreen
        |
        |${declarations.joinToString("\n\n")}
    """.trimMargin()

    @Test
    fun `allows a matching entry point, with and without a component`() {
        val code = file("@Composable fun CheckoutScreenUi(screen: CheckoutScreen, modifier: Modifier = Modifier) = Unit")
        val component = """
            package shop.checkout

            class CheckoutComponent(override val actions: CheckoutScreen.Actions) : CheckoutScreen
        """

        assertThat(lintScreenNames(code, CHECKOUT_SCREEN)).isEmpty()
        assertThat(lintScreenNames(code, CHECKOUT_SCREEN, component)).isEmpty()
    }

    @Test
    fun `reports the only entry point of a contract when its name differs`() {
        val finding = lintScreenNames(misnamed, CHECKOUT_SCREEN).single()

        assertThat(finding.message).isEqualTo(
            "Android entry point PaymentScreenUi takes CheckoutScreen, but its name is not CheckoutScreenUi. " +
                "Why: people and agents find the contract, the component and the platform screens of a feature by their shared prefix. " +
                "Fix: rename the function to CheckoutScreenUi, or take the contract it belongs to.",
        )
        assertThat(finding.entity.signature).isEqualTo("PaymentScreenUi")
        assertThat(finding.entity.location.source.line).isEqualTo(8)
    }

    @Test
    fun `reports the entry point only, not the matching component`() {
        val component = """
            package shop.checkout

            class CheckoutComponent(override val actions: CheckoutScreen.Actions) : CheckoutScreen
        """

        assertThat(lintScreenNames(component, CHECKOUT_SCREEN, misnamed)).isEmpty()
        assertThat(lintScreenNames(misnamed, CHECKOUT_SCREEN, component)).hasSize(1)
    }

    @Test
    fun `allows one matching view for two components that share a contract`() {
        val components = """
            package shop.checkout

            class GuestComponent(override val actions: CheckoutScreen.Actions) : CheckoutScreen

            class MemberComponent(override val actions: CheckoutScreen.Actions) : CheckoutScreen
        """
        val view = file("@Composable fun CheckoutScreenUi(screen: CheckoutScreen) = Unit")

        assertThat(lintScreenNames(components, CHECKOUT_SCREEN, view)).isEmpty()
        assertThat(lintScreenNames(view, CHECKOUT_SCREEN, components)).isEmpty()
        assertThat(lintScreenNames(misnamed, CHECKOUT_SCREEN, components)).hasSize(1)
    }

    @Test
    fun `takes the others for children when a matching entry point exists`() {
        val entryPoint = file("@Composable fun CheckoutScreenUi(screen: CheckoutScreen) = Unit")

        assertThat(lintScreenNames(misnamed, CHECKOUT_SCREEN, entryPoint)).isEmpty()
    }

    @Test
    fun `stays silent when several candidates exist and none matches`() {
        val second = file("@Composable fun CheckoutContent(screen: CheckoutScreen) = Unit")

        assertThat(lintScreenNames(misnamed, CHECKOUT_SCREEN, second)).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "@Composable private fun CheckoutHeader(screen: CheckoutScreen) = Unit",
            "@PreviewLightDark @Composable fun Showcase(screen: CheckoutScreen) = Unit",
            "@Composable fun Showcase(@PreviewParameter screen: CheckoutScreen) = Unit",
            "@Composable fun MockCheckout(screen: CheckoutScreen) = Unit",
            "@Composable fun ScreenScaffold(screen: CheckoutScreen, content: @Composable () -> Unit) = Unit",
            "@Composable fun ScreenScaffold(screen: CheckoutScreen, topBar: (@Composable () -> Unit)?) = Unit",
            "interface CartScreen\n\n@Composable fun Host(screen: CheckoutScreen, cart: CartScreen) = Unit",
            "@Composable fun Pager(vararg screens: CheckoutScreen) = Unit",
            "@Composable fun Pager(screens: List<CheckoutScreen>) = Unit",
            "@Composable fun Transition(from: CheckoutScreen, to: CheckoutScreen) = Unit",
            "@Composable fun rememberTitle(screen: CheckoutScreen): String = screen.toString()",
            "fun track(screen: CheckoutScreen) = Unit",
        ],
    )
    fun `does not take other roles for an entry point`(other: String) {
        assertThat(lintScreenNames(file(other), CHECKOUT_SCREEN)).isEmpty()
        assertThat(lintScreenNames(misnamed, CHECKOUT_SCREEN, file(other))).hasSize(1)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "@Composable fun String.Payment(screen: CheckoutScreen) = Unit",
            "@Composable fun Payment(screen: CheckoutScreen?) = Unit",
            "@Composable fun <T> Payment(screen: CheckoutScreen, item: T? = null) = Unit",
            "@Composable fun Payment(screen: CheckoutScreen, title: String) = Unit",
            "class Holder {\n    @Composable fun Payment(screen: CheckoutScreen) = Unit\n}",
            "typealias Contract = CheckoutScreen",
        ],
    )
    fun `stays silent when a composable may be a child or the entry point`(unclear: String) {
        assertThat(lintScreenNames(file(unclear), CHECKOUT_SCREEN)).isEmpty()
        assertThat(lintScreenNames(misnamed, CHECKOUT_SCREEN, file(unclear))).isEmpty()
    }

    @Test
    fun `allows callbacks and defaults next to the contract`() {
        val code = file(
            "@Composable fun PaymentScreenUi(screen: CheckoutScreen, onClose: () -> Unit, modifier: Modifier, title: String = \"\") = Unit",
        )

        assertThat(lintScreenNames(code, CHECKOUT_SCREEN)).hasSize(1)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "sealed interface TabScreen { data object Home : TabScreen }",
            "interface TabScreen { object Home : TabScreen }",
            "interface TabScreen\n\nenum class Tab : TabScreen { HOME }",
            "interface TabScreen\n\ndata class Tab(val id: Int) : TabScreen",
            "interface Screen",
        ],
    )
    fun `ignores a type that lists destinations`(destinations: String) {
        val name = if ("TabScreen" in destinations) "TabScreen" else "Screen"
        val code = """
            |import androidx.compose.runtime.Composable
            |
            |$destinations
            |
            |@Composable fun TabBar(selected: $name) = Unit
        """.trimMargin()

        assertThat(lintScreenNames(code)).isEmpty()
    }

    @Test
    fun `keeps contracts with the same name in two packages apart`() {
        val gift = """
            package shop.gift

            import androidx.compose.runtime.Composable

            interface CheckoutScreen

            @Composable fun CheckoutScreenUi(screen: CheckoutScreen) = Unit
        """

        assertThat(lintScreenNames(misnamed, CHECKOUT_SCREEN, gift)).hasSize(1)
        assertThat(lintScreenNames(gift, CHECKOUT_SCREEN, misnamed)).isEmpty()
    }

    @Test
    fun `reports both entry points when each takes the contract of the other`() {
        val code = file(
            "interface PaymentScreen",
            "@Composable fun PaymentScreenUi(screen: CheckoutScreen) = Unit",
            "@Composable fun CheckoutScreenUi(screen: PaymentScreen) = Unit",
        )

        val findings = lintScreenNames(code, CHECKOUT_SCREEN)

        assertThat(findings).hasSize(2)
        assertThat(findings.map { it.entity.signature }).doesNotHaveDuplicates()
    }

    @Test
    fun `stays silent when a composable without a contract already has the expected name`() {
        val stateless = file("@Composable fun CheckoutScreenUi(title: String) = Unit")

        assertThat(lintScreenNames(misnamed, CHECKOUT_SCREEN, stateless)).isEmpty()
    }

    @Test
    fun `takes the suffix and aliases from the config`() {
        val suffix = TestConfig("entryPointSuffixes" to listOf("View"))
        val alias = TestConfig("aliases" to listOf("shop.checkout.CheckoutScreen=PaymentScreenUi"))

        assertThat(lintScreenNames(misnamed, CHECKOUT_SCREEN, config = suffix).single().message).contains("its name is not CheckoutView.")
        assertThat(lintScreenNames(misnamed, CHECKOUT_SCREEN, config = alias)).isEmpty()
    }

    @Test
    fun `rejects an alias without its contract`() {
        val config = TestConfig("aliases" to listOf("PaymentScreenUi"))

        assertThatThrownBy { lintScreenNames(misnamed, CHECKOUT_SCREEN, config = config) }
            .hasStackTraceContaining("futured > ScreenNamePairing > aliases: 'PaymentScreenUi' is not")
    }

    @Test
    fun `keeps the identity of a finding when the parameters change`() {
        val edited = file("@Composable fun PaymentScreenUi(screen: CheckoutScreen, onClose: () -> Unit) = Unit")

        val before = lintScreenNames(misnamed, CHECKOUT_SCREEN).single().entity.signature
        assertThat(lintScreenNames(edited, CHECKOUT_SCREEN).single().entity.signature).isEqualTo(before)
    }

    @Test
    fun `respects Suppress`() {
        val code = file("@Suppress(\"ScreenNamePairing\") @Composable fun PaymentScreenUi(screen: CheckoutScreen) = Unit")

        assertThat(lintScreenNames(code, CHECKOUT_SCREEN)).isEmpty()
    }
}
