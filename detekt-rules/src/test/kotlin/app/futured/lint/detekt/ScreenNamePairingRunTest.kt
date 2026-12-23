package app.futured.lint.detekt

import dev.detekt.api.Issue
import dev.detekt.tooling.api.AnalysisMode
import dev.detekt.tooling.api.DetektProvider
import dev.detekt.tooling.api.IssuesFound
import dev.detekt.tooling.dsl.ProcessingSpecBuilder
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

/** The rule in a real detekt run with the shipped `config/config.yml`, on files in the folders of a project. */
class ScreenNamePairingRunTest {

    @TempDir
    lateinit var project: Path

    private val component = """
        package shop.checkout

        class PaymentComponent(override val actions: CheckoutScreen.Actions) : CheckoutScreen
    """.trimIndent()

    @Test
    fun `reports with type resolution, and light mode skips the rule`() {
        write("src/commonMain/kotlin/shop/checkout/CheckoutScreen.kt", CHECKOUT_SCREEN)
        write("src/commonMain/kotlin/shop/checkout/PaymentComponent.kt", component)

        assertThat(run(AnalysisMode.Full).map { it.entity.signature })
            .containsExactly("PaymentComponent\$PaymentComponent(shop.checkout.CheckoutScreen)")
        assertThat(run(AnalysisMode.Light)).isEmpty()
    }

    @Test
    fun `stays silent in full mode when the types are missing`() {
        write("src/iosMain/kotlin/shop/checkout/PaymentComponent.kt", component)
        write("src/androidMain/kotlin/shop/PaymentScreenUi.kt", "@Composable fun PaymentScreenUi(screen: CheckoutScreen) = Unit")

        assertThat(run(AnalysisMode.Full)).isEmpty()
    }

    @ParameterizedTest
    @CsvSource(
        // Another platform or flavor can hold the other implementation.
        "commonMain, androidMain, 0",
        "main, debug, 0",
        "free, free, 1",
        "androidMain, androidMain, 1",
        "main, main, 1",
        "desktopMain, desktopMain, 0",
        "jvmMain, jvmMain, 0",
    )
    fun `needs the component in the source set of its contract`(contractSet: String, componentSet: String, findings: Int) {
        write("src/$contractSet/kotlin/shop/checkout/CheckoutScreen.kt", CHECKOUT_SCREEN)
        write("src/$componentSet/kotlin/shop/checkout/PaymentComponent.kt", component)

        assertThat(run(AnalysisMode.Full)).hasSize(findings)
    }

    @ParameterizedTest
    @CsvSource("main, 1", "androidMain, 1", "commonMain, 1", "desktopMain, 0", "jvmMain, 0", "free, 0", "debug, 0")
    fun `needs the entry point in a shared or an Android source set`(sourceSet: String, findings: Int) {
        writeEntryPoint("src/$sourceSet/kotlin/shop")

        assertThat(run(AnalysisMode.Full)).hasSize(findings)
    }

    @ParameterizedTest
    @CsvSource(
        "app/src/commonMain/kotlin/com/src/features, 1",
        "app/src/desktopMain/kotlin/com/src/main, 0",
        "src/work/app/src/commonMain/kotlin/shop, 1",
        "src/main/app/src/desktopMain/kotlin/shop, 0",
    )
    fun `finds the source set next to other folders named src`(folder: String, findings: Int) {
        writeEntryPoint(folder)

        assertThat(run(AnalysisMode.Full)).hasSize(findings)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "src/test/kotlin/shop/PaymentComponent.kt",
            "src/commonTest/kotlin/shop/PaymentComponent.kt",
            "src/androidHostTest/kotlin/shop/PaymentComponent.kt",
            "src/iosSimulatorArm64Test/kotlin/shop/PaymentComponent.kt",
            "src/iosArm64Test/kotlin/shop/PaymentComponent.kt",
            "src/nativeTest/kotlin/shop/PaymentComponent.kt",
            "src/wasmJsTest/kotlin/shop/PaymentComponent.kt",
            "src/androidDeviceTest/kotlin/shop/PaymentComponent.kt",
            "src/androidTestDebug/kotlin/shop/PaymentComponent.kt",
            "src/testDebug/kotlin/shop/PaymentComponent.kt",
            "src/testFixtures/kotlin/shop/PaymentComponent.kt",
            "src/tests/kotlin/shop/PaymentComponent.kt",
            "src/integrationTests/kotlin/shop/PaymentComponent.kt",
            "build/generated/ksp/main/kotlin/shop/PaymentComponent.kt",
            "src/commonMain/kotlin/shop/_template/PaymentComponent.kt",
            "src/commonMain/kotlin/shop/_TemplateComponent.kt",
        ],
    )
    fun `skips tests, generated code and the template scaffolds`(path: String) {
        write(path, "$CHECKOUT_SCREEN\n\n" + component.substringAfter("\n"))

        assertThat(run(AnalysisMode.Full)).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "src/commonMain/kotlin/com/example/test/PaymentComponent.kt",
            "src/main/kotlin/com/example/commonTest/PaymentComponent.kt",
            "src/latestMain/kotlin/com/example/PaymentComponent.kt",
            "src/testflight/kotlin/com/example/PaymentComponent.kt",
        ],
    )
    fun `checks production code in a package or a flavor named like a test folder`(path: String) {
        write(path, "$CHECKOUT_SCREEN\n\n" + component.substringAfter("\n"))

        assertThat(run(AnalysisMode.Full)).hasSize(1)
    }

    @ParameterizedTest
    @CsvSource(
        "checkEntryPoints: true, PaymentComponent PaymentScreenUi",
        "checkComponents: false, PaymentScreenUi",
        "checkEntryPoints: false, PaymentComponent",
    )
    fun `takes a switch from the config file of a project`(override: String, reported: String) {
        write("src/main/kotlin/shop/checkout/PaymentComponent.kt", component)
        writeEntryPoint("src/main/kotlin/shop")
        write("config/lint-overrides.yml", "futured: { ScreenNamePairing: { $override } }")

        val issues = run(AnalysisMode.Full, overrides = project.resolve("config/lint-overrides.yml"))

        assertThat(issues.map { it.entity.signature.substringBefore('(').substringBefore('$') })
            .containsExactlyInAnyOrderElementsOf(reported.split(" "))
    }

    private fun writeEntryPoint(folder: String) {
        write("src/main/kotlin/androidx/compose/runtime/Composable.kt", "package androidx.compose.runtime\n\nannotation class Composable")
        write("src/main/kotlin/shop/checkout/CheckoutScreen.kt", CHECKOUT_SCREEN)
        write(
            "$folder/PaymentScreenUi.kt",
            """
                package shop

                import androidx.compose.runtime.Composable
                import shop.checkout.CheckoutScreen

                @Composable
                fun PaymentScreenUi(screen: CheckoutScreen) = Unit
            """.trimIndent(),
        )
    }

    private fun write(path: String, code: String) {
        project.resolve(path).also { it.parent.createDirectories() }.writeText(code)
    }

    /** With [overrides] the configs are those of a project: the default config, the team config and `config/lint-overrides.yml`. */
    private fun run(mode: AnalysisMode, overrides: Path? = null): List<Issue> {
        val spec = ProcessingSpecBuilder().apply {
            project {
                basePath = project
                inputPaths = listOf(project)
                analysisMode = mode
            }
            config {
                if (overrides == null) {
                    resources = listOf(checkNotNull(ScreenNamePairing::class.java.getResource("/config/config.yml")))
                } else {
                    // It includes the config.yml in the jar of the rules.
                    useDefaultConfig = true
                    configPaths = listOf(Path.of(System.getProperty("teamDetektConfig")), overrides)
                }
            }
        }.build()
        val result = DetektProvider.load().get(spec).run()
        assertThat(result.error).matches({ it == null || it is IssuesFound }, "is no crash")
        return checkNotNull(result.container).issues.filter { it.ruleInstance.id == "ScreenNamePairing" }
    }
}
