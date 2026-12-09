package app.futured.lint.gradle

import org.assertj.core.api.Assertions.assertThat
import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.File

/**
 * Builds a small project with the plugin, on the oldest supported Gradle and on the one this repository uses.
 * The plugin and the rule artifacts come from Maven Local, which the test task publishes to first.
 * `scripts/verify.sh` covers every tool end to end in `sample/`; these tests cover what only the plugin does.
 */
class FuturedLintPluginTest {

    @TempDir
    lateinit var projectDir: File

    @ParameterizedTest
    @ValueSource(strings = [OLDEST_GRADLE, CURRENT_GRADLE])
    fun `detekt and ktlint fail on a Futured rule and detekt writes the merged report`(gradleVersion: String) {
        writeProject(source = TRIGGER_SOURCE)

        val detekt = runner(gradleVersion, "detekt").buildAndFail()
        runner(gradleVersion, "ktlintCheck").buildAndFail()

        assertThat(detekt.output).contains("NoSecretTriggerWord")
        assertThat(projectDir.resolve("build/reports/detekt/merged.xml").readText()).contains("NoSecretTriggerWord")
        // ktlint-gradle writes the findings to its report, not to the build output.
        assertThat(projectDir.resolve(KTLINT_REPORT).readText()).contains("futured:no-secret-trigger-word")
    }

    @ParameterizedTest
    @ValueSource(strings = [OLDEST_GRADLE, CURRENT_GRADLE])
    fun `clean code passes detekt and ktlint`(gradleVersion: String) {
        writeProject(source = CLEAN_SOURCE)

        runner(gradleVersion, "detekt", "ktlintCheck").build()
    }

    @Test
    fun `the project override file changes the team config`() {
        writeProject(source = TRIGGER_SOURCE)
        write(
            "config/lint-overrides.yml",
            """
            futured:
              NoSecretTriggerWord:
                active: false
            """.trimIndent(),
        )

        runner(CURRENT_GRADLE, "detekt").build()
    }

    @Test
    fun `a baseline written by detektBaseline hides the existing findings`() {
        writeProject(source = TRIGGER_SOURCE)

        runner(CURRENT_GRADLE, "detektBaseline").build()
        runner(CURRENT_GRADLE, "detekt").build()

        assertThat(projectDir.resolve("config/detekt-baseline/$PROJECT_NAME.xml").readText())
            .contains("NoSecretTriggerWord")
    }

    @Test
    fun `a module that still applies detekt 1 fails with a fix`() {
        // The migration case: the old convention applies detekt 1 before app.futured.lint.
        // In the opposite order detekt 1 itself fails, on the `detekt` extension that already exists.
        writeProject(source = CLEAN_SOURCE, pluginsBefore = """id("io.gitlab.arturbosch.detekt") version "1.23.8"""")

        val result = runner(CURRENT_GRADLE, "help").buildAndFail()

        assertThat(result.output).contains("Fix: remove io.gitlab.arturbosch.detekt")
    }

    @Test
    fun `an old project detekt config fails with a fix`() {
        writeProject(source = CLEAN_SOURCE)
        write(
            "config/detekt.yml",
            """
            style:
              active: true
            """.trimIndent(),
        )

        val result = runner(CURRENT_GRADLE, "help").buildAndFail()

        assertThat(result.output).contains("Fix: move the project's changes to config/lint-overrides.yml")
    }

    private fun writeProject(source: String, pluginsBefore: String = "") {
        write(
            "settings.gradle.kts",
            """
            pluginManagement {
                repositories {
                    mavenLocal { content { includeGroup("app.futured.lint") } }
                    gradlePluginPortal()
                    mavenCentral()
                }
            }
            dependencyResolutionManagement {
                repositories {
                    mavenLocal { content { includeGroup("app.futured.lint") } }
                    mavenCentral()
                }
            }
            rootProject.name = "$PROJECT_NAME"
            """.trimIndent(),
        )
        // ktlint checks this script too, so it has no blank line when there is no extra plugin.
        val plugins = listOf("""kotlin("jvm") version "$OLDEST_KOTLIN"""", pluginsBefore, """id("app.futured.lint") version "$version"""")
            .filter { it.isNotEmpty() }
            .joinToString(separator = "\n", prefix = "plugins {\n", postfix = "\n}") { "    $it" }
        write("build.gradle.kts", plugins)
        write(
            ".editorconfig",
            """
            root = true

            [*.{kt,kts}]
            ktlint_code_style = android_studio
            """.trimIndent(),
        )
        write("src/main/kotlin/Main.kt", source)
    }

    /** Writes a file with the final newline that ktlint requires. */
    private fun write(path: String, text: String) {
        val file = projectDir.resolve(path)
        file.parentFile.mkdirs()
        file.writeText(text + "\n")
    }

    private fun runner(gradleVersion: String, vararg arguments: String): GradleRunner = GradleRunner.create()
        .withProjectDir(projectDir)
        .withGradleVersion(gradleVersion)
        .withArguments(*arguments, "--stacktrace")

    private companion object {
        const val OLDEST_GRADLE = "8.14.3"
        const val CURRENT_GRADLE = "9.3.1"
        const val OLDEST_KOTLIN = "2.2.21"
        const val PROJECT_NAME = "sample"
        const val KTLINT_REPORT = "build/reports/ktlint/ktlintMainSourceSetCheck/ktlintMainSourceSetCheck.txt"

        // Split in two so this file does not trigger the rules itself.
        const val TRIGGER_WORD = "SECRET_LINT_" + "TRIGGERING_WORD"
        const val CLEAN_SOURCE = "fun main() = Unit"
        val TRIGGER_SOURCE = """
            fun main() {
                val text = "$TRIGGER_WORD"
                check(text.isNotEmpty())
            }
        """.trimIndent()

        val version: String = System.getProperty("futuredLint.version")
    }
}
