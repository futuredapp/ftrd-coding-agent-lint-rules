package app.futured.lint.gradle

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class LintGateTest {

    @Test
    fun `a build without futuredLintCheck is not checked`() {
        assertThat(problems(tasks = setOf(":app:assembleDebug"), konsistModules = emptyMap())).isEmpty()
    }

    @Test
    fun `a lint run without a Konsist module fails with the fix`() {
        val problems = problems(tasks = setOf(":futuredLintCheck", ":app:detekt"), konsistModules = emptyMap())

        assertThat(problems).singleElement().asString()
            .contains("No module runs the Futured Konsist rules", "app.futured.lint:konsist-rules:1.0.0", "#3-konsist")
    }

    @Test
    fun `Konsist rules in another version than the plugin fail with the fix`() {
        val problems = problems(
            tasks = setOf(":futuredLintCheck", ":app:detekt"),
            konsistModules = mapOf(":konsistTest" to setOf("0.9.0")),
        )

        assertThat(problems).singleElement().asString().contains(
            ":konsistTest depends on app.futured.lint:konsist-rules:0.9.0, but app.futured.lint is 1.0.0.",
            "`version.ref = \"futuredLint\"`",
        )
    }

    @Test
    fun `Konsist rules without a version of their own are not checked`() {
        assertThat(problems(tasks = COMPLETE, konsistModules = mapOf(":konsistTest" to emptySet()))).isEmpty()
    }

    @Test
    fun `a lintCheck that runs every tool passes`() {
        assertThat(problems(tasks = COMPLETE)).isEmpty()
    }

    @Test
    fun `a lintCheck that skips tools names each one and how to add it`() {
        val problems = problems(tasks = COMPLETE - ":shared:ui:detekt" - ":app:ktlintCheck" - ":konsistTest:test")

        assertThat(problems).singleElement().asString()
            .contains("./gradlew lintCheck skips :app:ktlintCheck, :shared:ui:detekt, :konsistTest:test.")
            .contains("""dependsOn(":konsistTest:test")""", "`dev.detekt`", "`org.jlleitschuh.gradle.ktlint`")
    }

    @Test
    fun `only the hints for the skipped tools are given`() {
        val problems = problems(tasks = COMPLETE - ":konsistTest:test")

        assertThat(problems).singleElement().asString()
            .contains("""dependsOn(":konsistTest:test")""")
            .doesNotContain("dev.detekt", "org.jlleitschuh")
    }

    @Test
    fun `tasks left out with -x are not required`() {
        val withoutDetekt = COMPLETE.filterNot { it.endsWith(":detekt") }.toSet()

        assertThat(problems(tasks = withoutDetekt, excluded = listOf("detekt"))).isEmpty()
        assertThat(problems(tasks = COMPLETE - ":app:detekt", excluded = listOf(":app:detekt"))).isEmpty()
        assertThat(problems(tasks = COMPLETE - ":app:detekt", excluded = listOf("app:detekt"))).isEmpty()
        assertThat(problems(tasks = withoutDetekt, excluded = listOf(":app:detekt"))).singleElement().asString()
            .contains("skips :shared:ui:detekt.")
    }

    @Test
    fun `the root project tasks have no module in their path`() {
        val problems = problems(tasks = setOf(":futuredLintCheck", ":lintCheck"), lintModules = listOf(":"))

        assertThat(problems).singleElement().asString().contains("skips :detekt, :ktlintCheck, :konsistTest:test.")
    }

    @Test
    fun `without lintCheck the tools of other modules are not required`() {
        assertThat(problems(tasks = setOf(":futuredLintCheck", ":app:detekt"))).isEmpty()
    }

    @Test
    fun `with configure on demand a module's own lint run does not need the Konsist module`() {
        val moduleRun = setOf(":futuredLintCheck", ":app:detekt")

        assertThat(problems(tasks = moduleRun, konsistModules = emptyMap(), configureOnDemand = true)).isEmpty()
        assertThat(problems(tasks = moduleRun + ":lintCheck", konsistModules = emptyMap(), configureOnDemand = true))
            .anySatisfy { assertThat(it).contains("No module runs the Futured Konsist rules", "run its test from lintCheck") }
    }

    private fun problems(
        tasks: Set<String>,
        excluded: List<String> = emptyList(),
        lintModules: List<String> = listOf(":app", ":shared:ui"),
        konsistModules: Map<String, Set<String>> = mapOf(":konsistTest" to setOf("1.0.0")),
        configureOnDemand: Boolean = false,
    ) = LintGate.problems(tasks, excluded, lintModules, konsistModules, "app.futured.lint", "1.0.0", configureOnDemand)

    private companion object {
        val COMPLETE = setOf(
            ":futuredLintCheck",
            ":lintCheck",
            ":app:detekt",
            ":app:ktlintCheck",
            ":shared:ui:detekt",
            ":shared:ui:ktlintCheck",
            ":konsistTest:test",
        )
    }
}
