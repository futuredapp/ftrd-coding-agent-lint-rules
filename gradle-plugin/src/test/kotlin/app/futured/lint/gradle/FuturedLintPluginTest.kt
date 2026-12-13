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
        writeProject(source = "$USE_CASE_SOURCE\n\n$TRIGGER_SOURCE")

        val detekt = runner(gradleVersion, "detekt").buildAndFail()
        runner(gradleVersion, "ktlintCheck").buildAndFail()

        assertThat(detekt.output).contains("UseCaseShape")
        assertThat(projectDir.resolve("build/reports/detekt/merged.xml").readText()).contains("UseCaseShape")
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
        writeProject(source = USE_CASE_SOURCE)
        write(
            "config/lint-overrides.yml",
            """
            futured:
              UseCaseShape:
                nameSuffixes: ['UseCase', 'Case']
            """.trimIndent(),
        )

        runner(CURRENT_GRADLE, "detekt").build()
    }

    @Test
    fun `a baseline written by detektBaseline hides the existing findings`() {
        writeProject(source = USE_CASE_SOURCE)

        runner(CURRENT_GRADLE, "detektBaseline").build()
        runner(CURRENT_GRADLE, "detekt").build()

        assertThat(projectDir.resolve("config/detekt-baseline/$PROJECT_NAME.xml").readText())
            .contains("UseCaseShape")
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
    fun `a project without the team editorconfig block fails until futuredLintSync writes it`() {
        writeProject(source = CLEAN_SOURCE)
        write(".editorconfig", "root = true")

        val failed = runner(CURRENT_GRADLE, "detekt").buildAndFail()
        runner(CURRENT_GRADLE, "futuredLintSync").build()
        runner(CURRENT_GRADLE, "detekt", "ktlintCheck").build()

        assertThat(failed.output).contains(".editorconfig has no Futured block", "Fix: run ./gradlew futuredLintSync")
        assertThat(projectDir.resolve(".editorconfig").readText()).startsWith(EditorconfigBlock.BEGIN)
        // Without iosApp/.swiftlint.yml the project has no iOS app, so it gets no SwiftLint script.
        assertThat(projectDir.resolve(SwiftlintScript.PATH)).doesNotExist()
    }

    @Test
    fun `an iOS app with its own SwiftLint config fails with the migration`() {
        writeProject(source = CLEAN_SOURCE)
        write("iosApp/.swiftlint.yml", "disabled_rules:\n  - line_length")

        val check = runner(CURRENT_GRADLE, "check").buildAndFail()
        val sync = runner(CURRENT_GRADLE, "futuredLintSync").buildAndFail()

        assertThat(check.output).contains(
            "iosApp/.swiftlint.yml has no parent_config",
            "Fix: start iosApp/.swiftlint.yml with `parent_config: https://repo1.maven.org/",
        )
        assertThat(sync.output).contains("futuredLintSync updated .editorconfig, but can't update iosApp/.swiftlint.yml")
    }

    @Test
    fun `an iOS app that loads the team SwiftLint config passes once futuredLintSync writes swiftlint sh`() {
        writeProject(source = CLEAN_SOURCE)
        // A snapshot plugin is not on Maven Central, so any parent_config passes, see SwiftlintConfig.
        write("iosApp/.swiftlint.yml", "parent_config: ../swiftlint-config/swiftlint.yml\nstrict: true")

        val failed = runner(CURRENT_GRADLE, "check").buildAndFail()
        runner(CURRENT_GRADLE, "futuredLintSync").build()
        runner(CURRENT_GRADLE, "check").build()

        assertThat(failed.output).contains("iosApp/swiftlint.sh is missing", "Fix: run ./gradlew futuredLintSync")
        val script = projectDir.resolve(SwiftlintScript.PATH)
        assertThat(script).hasContent(File(teamSwiftlintScript).readText())
        assertThat(script.canExecute()).isTrue()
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
        write(".editorconfig", EditorconfigBlock.sync(null, File(teamEditorconfig).readText()).trimEnd())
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

        // Split in two so this file does not trigger the ktlint test rule itself.
        const val TRIGGER_WORD = "SECRET_LINT_" + "TRIGGERING_WORD"
        const val CLEAN_SOURCE = "fun main() = Unit"

        // LoginCase breaks the Futured detekt rule UseCaseShape: a use case named without the UseCase suffix.
        val USE_CASE_SOURCE = """
            interface UseCase<A, T>

            class LoginCase : UseCase<Unit, Unit>
        """.trimIndent()

        val TRIGGER_SOURCE = """
            fun main() {
                val text = "$TRIGGER_WORD"
                check(text.isNotEmpty())
            }
        """.trimIndent()

        val version: String = System.getProperty("futuredLint.version")
        val teamEditorconfig: String = System.getProperty("futuredLint.teamEditorconfig")
        val teamSwiftlintScript: String = System.getProperty("futuredLint.teamSwiftlintScript")
    }
}
