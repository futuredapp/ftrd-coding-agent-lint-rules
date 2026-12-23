package app.futured.lint.detekt

import dev.detekt.test.TestConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/** The shared component against its contract. */
class ScreenNamePairingComponentTest {

    private val misnamed = """
        package shop.checkout

        internal class PaymentComponent(override val actions: CheckoutScreen.Actions) : CheckoutScreen
    """

    @Test
    fun `allows a matching component without any platform screen`() {
        val code = """
            package shop.checkout

            internal class CheckoutComponent(override val actions: CheckoutScreen.Actions) : CheckoutScreen
        """

        assertThat(lintScreenNames(code, CHECKOUT_SCREEN)).isEmpty()
    }

    @Test
    fun `allows a contract without a component`() {
        assertThat(lintScreenNames(CHECKOUT_SCREEN)).isEmpty()
    }

    @Test
    fun `reports the only component of a contract when its name differs`() {
        val finding = lintScreenNames(misnamed, CHECKOUT_SCREEN).single()

        assertThat(finding.message).isEqualTo(
            "PaymentComponent is the only implementation of CheckoutScreen, but its name is not CheckoutComponent. " +
                "Why: people and agents find the contract, the component and the platform screens of a feature by their shared prefix. " +
                "Fix: rename the class to CheckoutComponent, or implement the contract it belongs to.",
        )
        assertThat(finding.entity.signature).endsWith("\$PaymentComponent")
        assertThat(finding.entity.location.source.line).isEqualTo(3)
    }

    @Test
    fun `reports a component without the component suffix`() {
        val code = """
            package shop.checkout

            class CheckoutPresenter(override val actions: CheckoutScreen.Actions) : CheckoutScreen
        """

        assertThat(lintScreenNames(code, CHECKOUT_SCREEN)).hasSize(1)
    }

    @Test
    fun `reports a component that delegates something else than the contract`() {
        val code = """
            package shop.checkout

            interface ComponentContext

            class PaymentComponent(context: ComponentContext, override val actions: CheckoutScreen.Actions) :
                CheckoutScreen,
                ComponentContext by context
        """

        assertThat(lintScreenNames(code, CHECKOUT_SCREEN)).hasSize(1)
    }

    @Test
    fun `takes a feature about previews for a feature`() {
        val code = """
            package shop.photo

            interface PhotoPreviewScreen

            class PreviewComponent : PhotoPreviewScreen
        """

        assertThat(lintScreenNames(code).single().message).contains("its name is not PhotoPreviewComponent.")
    }

    @Test
    fun `follows import aliases and qualified names to the contract`() {
        val aliased = """
            package shop.payment

            import shop.checkout.CheckoutScreen as Contract

            class PaymentComponent(override val actions: Contract.Actions) : Contract
        """
        val qualified = """
            package shop.payment

            class PaymentComponent(
                override val actions: shop.checkout.CheckoutScreen.Actions,
            ) : shop.checkout.CheckoutScreen
        """

        assertThat(lintScreenNames(aliased, CHECKOUT_SCREEN)).hasSize(1)
        assertThat(lintScreenNames(qualified, CHECKOUT_SCREEN)).hasSize(1)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "class GiftComponent(override val actions: CheckoutScreen.Actions) : CheckoutScreen",
            "class CheckoutComponent(override val actions: CheckoutScreen.Actions) : CheckoutScreen",
            "abstract class BaseComponent : CheckoutScreen",
            "object GuestCheckout : CheckoutScreen { override val actions = object : CheckoutScreen.Actions {} }",
            "interface GuestCheckoutScreen : CheckoutScreen",
            "typealias Contract = CheckoutScreen",
            "fun checkout(actions: CheckoutScreen.Actions): CheckoutScreen = object : CheckoutScreen { override val actions = actions }",
            "class LoggingCheckout(screen: CheckoutScreen) : CheckoutScreen by screen",
        ],
    )
    fun `stays silent when something else implements or can implement the contract`(other: String) {
        val variant = """
            package shop.other

            import shop.checkout.CheckoutScreen

            $other
        """

        assertThat(lintScreenNames(misnamed, CHECKOUT_SCREEN, variant)).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "class FakeCheckoutScreen(override val actions: CheckoutScreen.Actions) : CheckoutScreen",
            "object CheckoutScreenPreviews { " +
                "val screen = object : CheckoutScreen { override val actions = object : CheckoutScreen.Actions {} } }",
        ],
    )
    fun `does not count a preview or a mock as a second component`(double: String) {
        val doubles = "package shop.checkout\n\n$double"

        assertThat(lintScreenNames(misnamed, CHECKOUT_SCREEN, doubles)).hasSize(1)
        assertThat(lintScreenNames(doubles, CHECKOUT_SCREEN)).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "private class Payment(override val actions: CheckoutScreen.Actions) : CheckoutScreen",
            "open class Payment(override val actions: CheckoutScreen.Actions) : CheckoutScreen",
            "abstract class Payment : CheckoutScreen",
            "data class Payment(override val actions: CheckoutScreen.Actions) : CheckoutScreen",
            "object Payment : CheckoutScreen { override val actions = object : CheckoutScreen.Actions {} }",
            "class Payment(screen: CheckoutScreen) : CheckoutScreen by screen",
        ],
    )
    fun `ignores implementations that are no component`(implementation: String) {
        assertThat(lintScreenNames("package shop.checkout\n\n$implementation", CHECKOUT_SCREEN)).isEmpty()
    }

    @Test
    fun `ignores sealed screens, a bare Screen and classes`() {
        val code = """
            package shop.navigation

            interface Screen

            sealed interface TabScreen

            open class BaseScreen

            class Home : Screen

            class Cart : TabScreen

            class Profile : BaseScreen()
        """

        assertThat(lintScreenNames(code)).isEmpty()
    }

    @Test
    fun `stays silent for a class that implements two contracts`() {
        val code = """
            package shop.checkout

            interface PaymentScreen

            class PurchaseComponent(override val actions: CheckoutScreen.Actions) : CheckoutScreen, PaymentScreen
        """

        assertThat(lintScreenNames(code, CHECKOUT_SCREEN)).isEmpty()
    }

    @Test
    fun `keeps contracts with the same name in two packages apart`() {
        val otherFeature = """
            package shop.gift

            interface CheckoutScreen

            class CheckoutComponent : CheckoutScreen
        """

        assertThat(lintScreenNames(misnamed, CHECKOUT_SCREEN, otherFeature)).hasSize(1)
        assertThat(lintScreenNames(otherFeature, CHECKOUT_SCREEN, misnamed)).isEmpty()
    }

    @Test
    fun `reports both components when each implements the contract of the other`() {
        val code = """
            package shop.checkout

            interface PaymentScreen

            class PaymentComponent(override val actions: CheckoutScreen.Actions) : CheckoutScreen

            class CheckoutComponent : PaymentScreen
        """

        val findings = lintScreenNames(code, CHECKOUT_SCREEN)

        assertThat(findings.map { it.message.substringBefore(" is the only") }).containsExactly("PaymentComponent", "CheckoutComponent")
        assertThat(findings.map { it.entity.signature }).doesNotHaveDuplicates()
    }

    @Test
    fun `stays silent when an unrelated class already has the expected name`() {
        val unrelated = "package shop.checkout\n\nclass CheckoutComponent"

        assertThat(lintScreenNames(misnamed, CHECKOUT_SCREEN, unrelated)).isEmpty()
    }

    @Test
    fun `accepts an alias for its own contract only`() {
        val alias = TestConfig("aliases" to listOf("shop.checkout.CheckoutScreen=PaymentComponent"))
        val otherPackage = TestConfig("aliases" to listOf("shop.gift.CheckoutScreen=PaymentComponent"))

        assertThat(lintScreenNames(misnamed, CHECKOUT_SCREEN, config = alias)).isEmpty()
        assertThat(lintScreenNames(misnamed, CHECKOUT_SCREEN, config = otherPackage)).hasSize(1)
    }

    @Test
    fun `takes the suffixes from the config`() {
        val config = TestConfig("contractSuffixes" to listOf("Contract"), "componentSuffixes" to listOf("Presenter", "ViewModel"))
        val code = """
            package shop.checkout

            interface CheckoutContract

            interface GiftContract

            class CheckoutViewModel : CheckoutContract

            class GiftComponent : GiftContract
        """

        assertThat(lintScreenNames(code, config = config).single().message)
            .startsWith("GiftComponent is the only implementation of GiftContract, but its name is not GiftPresenter or GiftViewModel.")
    }

    @Test
    fun `keeps the identity of a finding when the class changes around the name`() {
        val edited = """
            package shop.checkout

            interface Tracked

            internal class PaymentComponent(val id: String, override val actions: CheckoutScreen.Actions) : CheckoutScreen, Tracked
        """

        val before = lintScreenNames(misnamed, CHECKOUT_SCREEN).single().entity.signature
        assertThat(lintScreenNames(edited, CHECKOUT_SCREEN).single().entity.signature).isEqualTo(before)
    }

    @Test
    fun `respects Suppress`() {
        val code = """
            package shop.checkout

            @Suppress("ScreenNamePairing")
            class PaymentComponent(override val actions: CheckoutScreen.Actions) : CheckoutScreen
        """

        assertThat(lintScreenNames(code, CHECKOUT_SCREEN)).isEmpty()
    }
}
