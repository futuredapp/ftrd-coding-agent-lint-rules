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
        assertThat(finding.entity.signature).isEqualTo("PaymentScreenUi(shop.checkout.CheckoutScreen)")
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
            "interface CartScreen\n\n@Composable fun Host(screen: CheckoutScreen, cart: CartScreen) = Unit",
            "@Composable fun Pager(vararg screens: CheckoutScreen) = Unit",
            "@Composable fun Pager(screens: List<CheckoutScreen>) = Unit",
            "@Composable fun Transition(from: CheckoutScreen, to: CheckoutScreen) = Unit",
            "@Composable fun CheckoutScreen.Render() = Unit",
            "@Composable fun <T : CheckoutScreen> Render(screen: T) = Unit",
            "@Composable fun Banner(screen: CheckoutScreen? = null) = Unit",
            "class Look { class Modifier }\n\n@Composable fun Header(screen: CheckoutScreen, mode: Look.Modifier) = Unit",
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

    @ParameterizedTest
    @ValueSource(
        strings = [
            "typealias Content = @Composable () -> Unit\n\n@Composable fun Frame(screen: CheckoutScreen, content: Content = {}) = Unit",
            "typealias Content = @Composable () -> Unit\n\n@Composable fun Frame(screen: CheckoutScreen, content: Content?) = Unit",
            "@Composable fun Frame(screen: CheckoutScreen, content: @Ui () -> Unit = {}) = Unit",
            "@DayNight @Composable fun Showcase(screen: CheckoutScreen) = Unit",
            "@DayNight annotation class Themes\n\n@Themes @Composable fun Showcase(screen: CheckoutScreen) = Unit",
            "@Preview annotation class Themes\n\n@Themes @Composable fun Showcase(screen: CheckoutScreen) = Unit",
            "@Composable fun Showcase(@Sample screen: CheckoutScreen) = Unit",
        ],
    )
    fun `knows scaffolds and previews by their types, not by their names`(other: String) {
        val code = """
            |package shop.other
            |
            |import androidx.compose.runtime.Composable
            |import androidx.compose.runtime.Composable as Ui
            |import androidx.compose.ui.tooling.preview.Preview
            |import androidx.compose.ui.tooling.preview.PreviewLightDark as DayNight
            |import androidx.compose.ui.tooling.preview.PreviewParameter as Sample
            |import shop.checkout.CheckoutScreen
            |
            |$other
        """.trimMargin()

        assertThat(lintScreenNames(code, CHECKOUT_SCREEN)).isEmpty()
        assertThat(lintScreenNames(misnamed, CHECKOUT_SCREEN, code)).hasSize(1)
    }

    @Test
    fun `does not take an annotation for a preview because of its name`() {
        val code = file("annotation class PreviewOnly", "@PreviewOnly @Composable fun PaymentScreenUi(screen: CheckoutScreen) = Unit")

        assertThat(lintScreenNames(code, CHECKOUT_SCREEN)).hasSize(1)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "@Composable fun Header(screen: CheckoutScreen, cart: Cart? = null) = Unit",
            "@Composable fun Header(screen: CheckoutScreen) = GeneratedUi(screen)",
            "@Generated @Composable fun Header(screen: CheckoutScreen) = Unit",
            "@Composable fun Render(screen: CheckoutScreen) = GeneratedUi(screen)\n\n@Composable fun Header(screen: CheckoutScreen) = Unit",
        ],
    )
    fun `stays silent when a type of a candidate does not resolve`(declarations: String) {
        val code = """
            |package shop.android
            |
            |import androidx.compose.runtime.Composable
            |import platform.CartScreen as Cart
            |import shop.checkout.CheckoutScreen
            |
            |$declarations
        """.trimMargin()

        assertThat(lintScreenNames(code, CHECKOUT_SCREEN, allowMissingTypes = true)).isEmpty()
    }

    @Test
    fun `reports next to a composable of a missing type, with and without the contract in a comment`() {
        listOf("// CheckoutScreen", "// nothing").forEach { comment ->
            val widget = """
                package shop.widget

                $comment
                @androidx.compose.runtime.Composable fun Widget(screen: MissingScreen) = Unit
            """

            assertThat(lintScreenNames(misnamed, CHECKOUT_SCREEN, widget, allowMissingTypes = true)).hasSize(1)
        }
    }

    @Test
    fun `takes an alias of a function type for a callback`() {
        val code = file(
            "typealias Close = () -> Unit",
            "@Composable fun PaymentScreenUi(screen: CheckoutScreen, onClose: Close, onBack: Close?) = Unit",
        )

        assertThat(lintScreenNames(code, CHECKOUT_SCREEN)).hasSize(1)
    }

    @Test
    fun `counts a candidate through an alias in a file that never names the contract`() {
        val alias = "package shop.checkout\n\ntypealias Contract = CheckoutScreen"
        val second = "@androidx.compose.runtime.Composable fun Second(screen: shop.checkout.Contract) = Unit"

        assertThat(lintScreenNames(misnamed, CHECKOUT_SCREEN, alias)).hasSize(1)
        assertThat(lintScreenNames(misnamed, CHECKOUT_SCREEN, alias, second)).isEmpty()
    }

    @Test
    fun `reports when the expected name is taken in another package`() {
        val other = "package shop.other\n\n@androidx.compose.runtime.Composable fun CheckoutScreenUi(title: String) = Unit"

        assertThat(lintScreenNames(misnamed, CHECKOUT_SCREEN, other)).hasSize(1)
    }

    @Test
    fun `gives overloads for two contracts two stable identities`() {
        fun details(extra: String) = file(
            "@Composable fun Details(screen: CheckoutScreen$extra) = Unit",
            "@Composable fun Details(screen: shop.cart.CartScreen$extra) = Unit",
        )

        val identities = lintScreenNames(details(""), CHECKOUT_SCREEN, CART_SCREEN).map { it.entity.signature }

        assertThat(identities).containsExactly("Details(shop.checkout.CheckoutScreen)", "Details(shop.cart.CartScreen)")
        assertThat(lintScreenNames(details(", onClose: () -> Unit"), CHECKOUT_SCREEN, CART_SCREEN).map { it.entity.signature })
            .isEqualTo(identities)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "@Composable private fun Route(screen: CheckoutScreen) { PaymentScreenUi(screen) }",
            "@Composable fun Frame(screen: CheckoutScreen, content: @Composable () -> Unit) { PaymentScreenUi(screen); content() }",
            "@Composable private fun Route(screen: CheckoutScreen) { Box { PaymentScreenUi(screen) } }",
            "@Composable private fun Route(screen: CheckoutScreen) { Slots(top = { PaymentScreenUi(screen) }) }",
            "@Composable private fun Route(screen: CheckoutScreen) = PaymentScreenUi(screen)",
            "@Composable fun rememberPayment(screen: CheckoutScreen): Int { PaymentScreenUi(screen); return 1 }",
            "@Composable private fun Route(screen: CheckoutScreen) { Renamed(screen) }",
            "@Composable private fun Outer(screen: CheckoutScreen) { Inner(screen) }\n\n" +
                "@Composable private fun Inner(screen: CheckoutScreen) { PaymentScreenUi(screen) }",
        ],
    )
    fun `takes a composable for a child when another one with the contract calls it`(caller: String) {
        val callers = """
            |package shop.route
            |
            |import androidx.compose.runtime.Composable
            |import shop.android.PaymentScreenUi
            |import shop.android.PaymentScreenUi as Renamed
            |import shop.checkout.CheckoutScreen
            |
            |@Composable fun Box(content: @Composable () -> Unit) = content()
            |
            |@Composable fun Slots(top: @Composable () -> Unit) = top()
            |
            |$caller
        """.trimMargin()

        assertThat(lintScreenNames(misnamed, CHECKOUT_SCREEN, callers)).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            // The normal layout: the entry point calls its private children.
            "@Composable fun PaymentScreenUi(screen: CheckoutScreen) { Content(screen) }\n\n" +
                "@Composable private fun Content(screen: CheckoutScreen) = Unit",
            // Recursion, directly and through the children.
            "@Composable fun PaymentScreenUi(screen: CheckoutScreen) { PaymentScreenUi(screen) }",
            "@Composable fun PaymentScreenUi(screen: CheckoutScreen) { Content(screen) }\n\n" +
                "@Composable private fun Content(screen: CheckoutScreen) { PaymentScreenUi(screen) }",
            "@Composable fun PaymentScreenUi(screen: CheckoutScreen) { Content(screen) }\n\n" +
                "@Composable private fun Content(screen: CheckoutScreen) { Footer(screen) }; " +
                "@Composable private fun Footer(screen: CheckoutScreen) { PaymentScreenUi(screen) }",
            // A preview shows the entry point, it is not its parent.
            "@Composable fun PaymentScreenUi(screen: CheckoutScreen) = Unit\n\n" +
                "@PreviewLightDark @Composable private fun Showcase(screen: CheckoutScreen) { PaymentScreenUi(screen) }",
            "@Composable fun PaymentScreenUi(screen: CheckoutScreen) = Unit\n\n" +
                "@Composable fun FakeRoute(screen: CheckoutScreen) { PaymentScreenUi(screen) }",
            // Another function with the same name.
            "@Composable fun PaymentScreenUi(screen: CheckoutScreen) = Unit\n\n" +
                "@Composable fun PaymentScreenUi(title: String) = Unit; " +
                "@Composable private fun Content(screen: CheckoutScreen) { PaymentScreenUi(screen.toString()) }",
            // A host without the contract in its signature is where an entry point belongs.
            "@Composable fun PaymentScreenUi(screen: CheckoutScreen) = Unit\n\n" +
                "@Composable fun Navigation(create: () -> CheckoutScreen) { PaymentScreenUi(create()) }",
        ],
    )
    fun `reports an entry point that only its own children, a preview or a host call`(declarations: String) {
        assertThat(lintScreenNames(file(declarations), CHECKOUT_SCREEN)).hasSize(1)
    }

    @Test
    fun `reports every mismatch of one compilation, whichever file comes first`() {
        val gift = file("interface GiftScreen", "@Composable fun PresentScreenUi(screen: GiftScreen) = Unit")

        assertThat(lintScreenNames(misnamed, CHECKOUT_SCREEN, gift)).hasSize(1)
        assertThat(lintScreenNames(gift, CHECKOUT_SCREEN, misnamed)).hasSize(1)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "typealias Pages = List<CheckoutScreen>; @Composable fun Pager(screens: Pages = emptyList()) = Unit",
            "interface State<T>; @Composable fun Pager(screen: State<CheckoutScreen>? = null) = Unit",
            "class CheckoutComponent : CheckoutScreen; @Composable fun Pager(screen: CheckoutComponent = CheckoutComponent()) = Unit",
        ],
    )
    fun `needs one direct parameter of the contract itself`(declarations: String) {
        val contract = "package shop.checkout\n\ninterface CheckoutScreen"

        assertThat(lintScreenNames(file(declarations), contract)).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "@Composable fun GuestScreenUi(screen: GuestScreen) { Header(screen) }",
            "@Composable fun GuestScreen.Render() { Header(this) }",
            "@Composable fun <T : GuestScreen> Render(screen: T) { Header(screen) }",
        ],
    )
    fun `takes a parent with a more specific contract for a parent`(parent: String) {
        val header = "@Composable fun Header(screen: CheckoutScreen) = Unit"

        assertThat(lintScreenNames(file("interface GuestScreen : CheckoutScreen", header, parent), CHECKOUT_SCREEN)).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "private val Route: @Composable (CheckoutScreen) -> Unit = { Header(it) }",
            "typealias Content = @Composable (CheckoutScreen) -> Unit; private val Route: Content = { Header(it) }",
            "private val Route: @Composable CheckoutScreen.() -> Unit = { Header(this) }",
            "private val Route: @Composable (CheckoutScreen) -> Unit get() = { Header(it) }",
            "private val Route = @Composable { screen: CheckoutScreen -> Header(screen) }",
            "interface GuestScreen : CheckoutScreen; private val Route: @Composable (GuestScreen) -> Unit = { Header(it) }",
            "@Composable fun Frame(content: @Composable (CheckoutScreen) -> Unit = { Header(it) }) = Unit",
            "private fun route(): @Composable (CheckoutScreen) -> Unit = { Header(it) }",
        ],
    )
    fun `takes a composable lambda with the contract for a parent`(parent: String) {
        val header = "@Composable fun Header(screen: CheckoutScreen) = Unit"

        assertThat(lintScreenNames(file(header, parent), CHECKOUT_SCREEN)).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "class Child(val screen: CheckoutScreen); @Composable fun Navigation(child: Child) { PaymentScreenUi(child.screen) }",
            "class Child(val screen: CheckoutScreen); @Composable fun Host(child: Child) { child.screen.let { PaymentScreenUi(it) } }",
            "class Child(val screen: CheckoutScreen); val Navigation: @Composable (Child) -> Unit = { PaymentScreenUi(it.screen) }",
            "val PreviewRoute: @Composable (CheckoutScreen) -> Unit = { PaymentScreenUi(it) }",
        ],
    )
    fun `reports an entry point that a navigation host or its own lambda calls`(caller: String) {
        val entryPoint = "@Composable fun PaymentScreenUi(screen: CheckoutScreen) = Unit"

        assertThat(lintScreenNames(file(entryPoint, caller), CHECKOUT_SCREEN)).hasSize(1)
    }

    @Test
    fun `takes a lambda that the entry point calls for its child`() {
        val entryPoint = "@Composable fun PaymentScreenUi(screen: CheckoutScreen) { Content(screen) }"
        val content = "private val Content: @Composable (CheckoutScreen) -> Unit = { PaymentScreenUi(it) }"

        assertThat(lintScreenNames(file(entryPoint, content), CHECKOUT_SCREEN)).hasSize(1)
    }

    @Test
    fun `takes a nullable Unit for a value`() {
        val sale = file("interface SaleScreen { val title: String? }")
        val banner = "@Composable fun Label(text: String) = Unit; @Composable fun Banner(s: SaleScreen) = s.title?.let { Label(it) }"

        assertThat(lintScreenNames(file(banner), CHECKOUT_SCREEN, sale)).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "@Missing annotation class Phones; @Phones @Composable fun Showcase(screen: CheckoutScreen) = Unit",
            "@Missing annotation class A; @A annotation class Phones; @Phones @Composable fun Show(screen: CheckoutScreen) = Unit",
            "@Composable fun Frame(screen: CheckoutScreen, content: @Ui () -> Unit) = Unit",
            "typealias Slot = @Ui () -> Unit; @Composable fun Frame(screen: CheckoutScreen, content: Slot) = Unit",
            "typealias Slot = @Ui () -> Unit; typealias Top = Slot; @Composable fun Frame(screen: CheckoutScreen, content: Top?) = Unit",
        ],
    )
    fun `stays silent when an annotation in a signature may be a preview or a slot`(declarations: String) {
        assertThat(lintScreenNames(file(declarations), CHECKOUT_SCREEN, allowMissingTypes = true)).isEmpty()
    }

    @Test
    fun `reports next to an overload for a contract of the same name`() {
        val contracts = "object A { interface OrderScreen }; object B { interface OrderScreen }"
        val first = "@Composable fun OrderScreenUi(screen: A.OrderScreen) = Unit"
        val second = "@Composable fun PaymentScreenUi(screen: B.OrderScreen) = Unit"

        assertThat(lintScreenNames(file(contracts, first, second), CHECKOUT_SCREEN).map { it.entity.signature })
            .containsExactly("PaymentScreenUi(shop.android.B.OrderScreen)")
    }
}
