package app.futured.lint.detekt

import dev.detekt.test.TestConfig
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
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
        assertThat(finding.entity.signature).isEqualTo("PaymentComponent\$PaymentComponent(shop.checkout.CheckoutScreen)")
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

    @Test
    fun `stays silent when a second contract comes through another supertype`() {
        val code = """
            package shop.checkout

            import shop.cart.CartScreen

            interface Paid : CartScreen

            class SharedComponent(override val actions: CheckoutScreen.Actions, paid: Paid) : CheckoutScreen, Paid by paid
        """

        assertThat(lintScreenNames(code, CHECKOUT_SCREEN, CART_SCREEN)).isEmpty()
    }

    @Test
    fun `takes a contract over the general one it extends`() {
        val code = """
            package shop.gift

            interface BaseScreen

            interface GiftScreen : BaseScreen

            class PresentComponent : GiftScreen
        """

        assertThat(lintScreenNames(code).single().message).contains("its name is not GiftComponent.")
    }

    @Test
    fun `counts an implementation through a base class`() {
        val base = """
            package shop.checkout

            open class BaseComponent : Marker

            interface Marker
        """
        val inherited = """
            package shop.checkout

            fun interface Unrelated {
                fun run()
            }

            class GuestComponent(screen: CheckoutScreen) : Wrapper(screen)

            abstract class Wrapper(screen: CheckoutScreen) : CheckoutScreen by screen
        """

        assertThat(lintScreenNames(misnamed, CHECKOUT_SCREEN, base)).hasSize(1)
        assertThat(lintScreenNames(misnamed, CHECKOUT_SCREEN, inherited)).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(strings = ["import platform.CartScreen as Cart", "import platform.Tracked as Cart"])
    fun `stays silent when a supertype does not resolve, whatever its name`(missing: String) {
        val code = """
            package shop.checkout

            $missing

            class SharedComponent(override val actions: CheckoutScreen.Actions) : CheckoutScreen, Cart
        """

        assertThat(lintScreenNames(code, CHECKOUT_SCREEN, allowMissingTypes = true)).isEmpty()
    }

    @Test
    fun `reports next to a class whose own supertype does not resolve`() {
        val code = """
            package shop.checkout

            // CheckoutScreen
            class Widget : MissingScreen

            class PaymentComponent(override val actions: CheckoutScreen.Actions) : CheckoutScreen
        """

        assertThat(lintScreenNames(code, CHECKOUT_SCREEN, allowMissingTypes = true)).hasSize(1)
    }

    @Test
    fun `takes a test double word only as a whole word`() {
        val code = """
            package shop.checkout

            class GiftComponent(override val actions: CheckoutScreen.Actions) : CheckoutScreen
        """
        val second = """
            package shop.checkout

            class MockingbirdComponent(override val actions: CheckoutScreen.Actions) : CheckoutScreen
        """

        assertThat(lintScreenNames(code, CHECKOUT_SCREEN, second)).isEmpty()
        assertThat(lintScreenNames(second, CHECKOUT_SCREEN)).hasSize(1)
    }

    @Test
    fun `sees through a type alias of the contract`() {
        val code = """
            package shop.checkout

            private typealias Contract = CheckoutScreen

            class PaymentComponent(override val actions: CheckoutScreen.Actions) : Contract

            @androidx.compose.runtime.Composable
            fun PaymentScreenUi(screen: Contract) = Unit
        """

        assertThat(lintScreenNames(code, CHECKOUT_SCREEN)).hasSize(2)
    }

    @Test
    fun `counts an implementation through an alias in a file that never names the contract`() {
        val alias = "package shop.checkout\n\ntypealias Contract = CheckoutScreen"
        val second = """
            package shop.checkout

            object Second {
                fun create(contract: Contract): Contract = object : Contract by contract {}
            }
        """

        assertThat(lintScreenNames(misnamed, CHECKOUT_SCREEN, alias)).hasSize(1)
        assertThat(lintScreenNames(misnamed, CHECKOUT_SCREEN, alias, second)).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "package shop.other\n\nclass CheckoutComponent",
            "package shop.checkout\n\nclass Holder { private class CheckoutComponent }",
        ],
    )
    fun `reports when the expected name is taken in another scope`(other: String) {
        assertThat(lintScreenNames(misnamed, CHECKOUT_SCREEN, other)).hasSize(1)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "object CheckoutComponent",
            "typealias CheckoutComponent = String",
            "class CheckoutComponent : shop.gift.CheckoutScreen",
        ],
    )
    fun `stays silent when the expected name is taken in the package`(other: String) {
        val gift = "package shop.gift\n\ninterface CheckoutScreen"

        assertThat(lintScreenNames(misnamed, CHECKOUT_SCREEN, gift, "package shop.checkout\n\n$other")).isEmpty()
    }

    @Test
    fun `accepts every Kotlin identifier in an alias`() {
        val code = """
            package shop.`in`

            interface ÜberScreen

            class GastComponent : ÜberScreen
        """

        assertThat(lintScreenNames(code)).hasSize(1)
        listOf("shop.in.ÜberScreen=GastComponent", "shop.`in`.ÜberScreen=`GastComponent`").forEach {
            assertThat(lintScreenNames(code, config = TestConfig("aliases" to listOf(it)))).isEmpty()
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["contractSuffixes", "componentSuffixes", "entryPointSuffixes"])
    fun `rejects a missing or blank suffix`(option: String) {
        listOf(emptyList(), listOf("")).forEach { suffixes ->
            assertThatThrownBy { lintScreenNames("class Anything", config = TestConfig(option to suffixes)) }
                .hasStackTraceContaining("futured > ScreenNamePairing > $option")
        }
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "actual class PaymentComponent : CheckoutScreen, shop.cart.CartScreen",
            "actual class PaymentComponent(screen: CheckoutScreen) : CheckoutScreen by screen",
            "actual class PaymentComponent : CheckoutScreen, Missing",
        ],
    )
    fun `looks at the expect class and its actual ones together`(actual: String) {
        val contract = "package shop.checkout\n\ninterface CheckoutScreen"
        val expect = "package shop.checkout\n\nexpect class PaymentComponent : CheckoutScreen"
        fun lint(other: String) =
            lintScreenNames(expect, contract, CART_SCREEN, "package shop.checkout\n\n$other", allowMissingTypes = true)

        assertThat(lint("actual class PaymentComponent : CheckoutScreen")).hasSize(1)
        assertThat(lint(actual)).isEmpty()
    }

    @Test
    fun `looks for the expected name next to the component`() {
        fun lint(vararg declarations: String) = lintScreenNames(
            "package shop.checkout; " + declarations.joinToString("; "),
            "package shop.checkout; interface CheckoutScreen",
        )

        assertThat(lint("class Group { class CheckoutComponent; class PaymentComponent : CheckoutScreen }")).isEmpty()
        assertThat(lint("class CheckoutComponent", "class Group { class PaymentComponent : CheckoutScreen }")).hasSize(1)
    }

    @Test
    fun `counts a name as free only when the rule reports its owner`() {
        val contracts = "package shop.checkout; interface CheckoutScreen; interface CartScreen; interface GiftScreen"
        fun lint(vararg classes: String) =
            lintScreenNames("package shop.checkout; " + classes.joinToString("; "), contracts).map { it.entity.signature }

        // The name belongs to one of several components of the cart, which are free in their names.
        assertThat(lint("class PaymentComponent : CheckoutScreen", "class CheckoutComponent : CartScreen", "class Other : CartScreen"))
            .isEmpty()
        // The owner cannot move either, because its own name is taken.
        assertThat(lint("class PaymentComponent : CheckoutScreen", "class CheckoutComponent : CartScreen", "object CartComponent"))
            .isEmpty()
        // Three in a circle all move.
        assertThat(
            lint("class CartComponent : CheckoutScreen", "class GiftComponent : CartScreen", "class CheckoutComponent : GiftScreen"),
        ).hasSize(3)
    }

    @Test
    fun `reports when only a type argument of the contract does not resolve`() {
        val code = "package shop.order; interface OrderScreen<T>; class PaymentComponent : OrderScreen<Model>"

        assertThat(lintScreenNames(code, allowMissingTypes = true)).hasSize(1)
    }

    /** Findings in [declarations] of the package `shop.checkout`, by the name of the class. */
    private fun namesIn(vararg declarations: String, others: List<String> = emptyList()): List<String> = lintScreenNames(
        "package shop.checkout; " + declarations.joinToString("; "),
        "package shop.checkout; interface CheckoutScreen; interface CartScreen",
        *others.toTypedArray(),
        allowMissingTypes = true,
    ).map { it.entity.signature.substringBefore('$') }

    @Test
    fun `takes a class in a preview parameter provider for sample data`() {
        val sample = "class Sample : CheckoutScreen"
        val base = "abstract class Base<T> : androidx.compose.ui.tooling.preview.PreviewParameterProvider<T>"
        val provider = "$base; class Screens : Base<CheckoutScreen>() { $sample }"

        assertThat(namesIn(provider)).isEmpty()
        assertThat(namesIn("class PaymentComponent : CheckoutScreen", provider)).containsExactly("PaymentComponent")
        assertThat(namesIn("class PaymentComponent : CheckoutScreen", "class Screens { $sample }")).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            """@Suppress("ScreenNamePairing") class CheckoutComponent : CartScreen""",
            """@Suppress("unused", "detekt:ScreenNamePairing") class CheckoutComponent : CartScreen""",
            """@SuppressWarnings("all") class CheckoutComponent : CartScreen""",
        ],
    )
    fun `counts the name of a suppressed component as taken`(owner: String) {
        assertThat(namesIn("class PaymentComponent : CheckoutScreen", owner)).isEmpty()
        assertThat(namesIn("class PaymentComponent : CheckoutScreen", """@Suppress("unused") class CheckoutComponent : CartScreen"""))
            .containsExactly("PaymentComponent", "CheckoutComponent")
    }

    @Test
    fun `counts a name as taken when the suppression is around its owner`() {
        val file = """
            @file:Suppress("ScreenNamePairing")
            package shop.checkout

            class CheckoutComponent : CartScreen
        """
        val sibling = """@Suppress("ScreenNamePairing") class CheckoutComponent : CartScreen"""

        assertThat(namesIn("class PaymentComponent : CheckoutScreen", others = listOf(file))).isEmpty()
        assertThat(namesIn("class Group { class PaymentComponent : CheckoutScreen; $sibling }")).isEmpty()
    }

    @Test
    fun `stays silent when two components need the same name`() {
        val contracts = listOf("package guest; interface OrderScreen", "package member; interface OrderScreen")
        val guest = "class GuestComponent : guest.OrderScreen"
        val member = "class MemberComponent : member.OrderScreen"

        assertThat(namesIn(guest, member, others = contracts)).isEmpty()
        assertThat(namesIn(guest, "class Group { $member }", others = contracts)).containsExactly("GuestComponent", "Group.MemberComponent")
        // Only one of them moves.
        assertThat(namesIn(guest, """@Suppress("ScreenNamePairing") $member""", others = contracts)).containsExactly("GuestComponent")
        assertThat(namesIn(guest, member, "class Second : member.OrderScreen", others = contracts)).containsExactly("GuestComponent")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "actual class Group { actual class PaymentComponent : CheckoutScreen, CartScreen }",
            "actual class Group { actual class PaymentComponent(screen: CheckoutScreen) : CheckoutScreen by screen }",
            "class Real { class PaymentComponent : CheckoutScreen, CartScreen }; actual typealias Group = Real",
        ],
    )
    fun `looks at the actual part of a class in an expect class`(actual: String) {
        val expect = "expect class Group { class PaymentComponent : CheckoutScreen }"
        fun lint(other: String) = namesIn(expect, others = listOf("package shop.checkout; $other"))

        assertThat(lint("actual class Group { actual class PaymentComponent : CheckoutScreen }")).containsExactly("Group.PaymentComponent")
        assertThat(lint(actual)).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "class Real : CheckoutScreen, CartScreen; actual typealias PaymentComponent = Real",
            "class Real(screen: CheckoutScreen) : CheckoutScreen by screen; actual typealias PaymentComponent = Real",
            "actual typealias PaymentComponent = Missing",
        ],
    )
    fun `follows an actual type alias to its class`(actual: String) {
        fun lint(other: String) =
            namesIn("expect class PaymentComponent : CheckoutScreen", others = listOf("package shop.checkout; $other"))

        assertThat(lint("class Real : CheckoutScreen; actual typealias PaymentComponent = Real")).containsExactly("PaymentComponent")
        assertThat(lint(actual)).isEmpty()
    }
}
