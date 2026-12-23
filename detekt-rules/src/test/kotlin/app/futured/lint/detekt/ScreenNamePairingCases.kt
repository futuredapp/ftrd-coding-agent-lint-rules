package app.futured.lint.detekt

import dev.detekt.api.Finding
import dev.detekt.test.TestConfig
import dev.detekt.test.lintWithContext
import dev.detekt.test.utils.KotlinEnvironmentContainer
import dev.detekt.test.utils.createEnvironment

/** Stands in for the Compose runtime, which is not on the test classpath. */
private val COMPOSE = """
    package androidx.compose.runtime

    @Target(AnnotationTarget.FUNCTION, AnnotationTarget.TYPE, AnnotationTarget.PROPERTY_GETTER)
    annotation class Composable
""".trimIndent()

private val COMPOSE_UI = """
    package androidx.compose.ui

    interface Modifier {
        companion object : Modifier
    }
""".trimIndent()

private val COMPOSE_PREVIEW = """
    package androidx.compose.ui.tooling.preview

    @Repeatable
    annotation class Preview

    @Preview
    @Preview
    annotation class PreviewLightDark

    annotation class PreviewParameter

    interface PreviewParameterProvider<T>
""".trimIndent()

internal val CART_SCREEN = """
    package shop.cart

    interface CartScreen
""".trimIndent()

internal val CHECKOUT_SCREEN = """
    package shop.checkout

    interface CheckoutScreen {
        val actions: Actions

        interface Actions
    }
""".trimIndent()

private val environment: KotlinEnvironmentContainer = createEnvironment()

/**
 * Findings in [code]. [others] are further files of the same compilation, which the rule can look up but does not visit.
 * [allowMissingTypes] lets [code] use types that do not exist, as in a compilation with a missing dependency.
 */
internal fun lintScreenNames(
    code: String,
    vararg others: String,
    config: TestConfig = TestConfig(),
    environment: KotlinEnvironmentContainer = app.futured.lint.detekt.environment,
    allowMissingTypes: Boolean = false,
): List<Finding> {
    val files = listOf(COMPOSE, COMPOSE_UI, COMPOSE_PREVIEW) + others.map { it.trimIndent() }
    return ScreenNamePairing(config).lintWithContext(
        environment,
        code.trimIndent(),
        *files.toTypedArray(),
        allowCompilationErrors = allowMissingTypes,
    )
}
