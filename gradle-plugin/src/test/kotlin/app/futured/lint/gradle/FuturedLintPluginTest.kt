package app.futured.lint.gradle

import org.assertj.core.api.Assertions.assertThat
import org.gradle.testkit.runner.BuildResult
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
    fun `detekt checks tests, flavors and Kotlin in src main java`() {
        writeProject(source = CLEAN_SOURCE)
        write("src/main/java/Login.kt", USE_CASE_SOURCE)
        write("src/test/kotlin/LoginTest.kt", "// TODO read the user from a fixture\nclass LoginTest")
        write("src/demo/kotlin/Demo.kt", "fun scale(value: Int): Int = value * 4242")

        val result = runner(CURRENT_GRADLE, "detekt").buildAndFail()

        assertThat(result.output).contains("Login.kt", "UseCaseShape", "LoginTest.kt", "ForbiddenComment", "Demo.kt", "MagicNumber")
    }

    @Test
    fun `UseCaseShape leaves a use case fake in the tests alone`() {
        writeProject(source = CLEAN_SOURCE)
        write("src/main/kotlin/UseCase.kt", "interface UseCase<A, T>")
        write(
            "src/test/kotlin/FakeLoginUseCase.kt",
            """
            class FakeLoginUseCase : UseCase<Unit, Unit> {
                var calls = 0
            }
            """.trimIndent(),
        )

        runner(CURRENT_GRADLE, "detekt").build()
    }

    @Test
    fun `the project override file changes the team config`() {
        writeProject(source = USE_CASE_SOURCE, sourcePath = "src/main/kotlin/UseCase.kt")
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
    fun `DecisionComplexMethod reports a complex function once, in place of detekt's CyclomaticComplexMethod`() {
        writeProject(source = complexFunction("complex"))

        val findings = complexityFindings(runner(CURRENT_GRADLE, "detekt").buildAndFail())

        assertThat(findings).singleElement().asString()
            .contains("complex has complexity 15, the limit is 14: 14 if, 1 for the function itself.", "[DecisionComplexMethod]")
    }

    @Test
    fun `DecisionComplexMethod follows every form of Suppress, also the ones written for detekt's rule`() {
        val names = listOf(
            "DecisionComplexMethod",
            "futured:DecisionComplexMethod",
            "CyclomaticComplexMethod",
            "detekt:CyclomaticComplexMethod",
            "complexity:CyclomaticComplexMethod",
            "complexity.CyclomaticComplexMethod",
            // Not an alias: it names the whole complexity rule set, so it doesn't silence our rule.
            "complexity",
        )
        val functions = names.mapIndexed { index, name ->
            """
            // reason: the test needs a suppressed finding
            @Suppress("$name")
            """.trimIndent() + "\n" + complexFunction("suppressed$index")
        }
        writeProject(source = functions.joinToString("\n\n"))

        val findings = complexityFindings(runner(CURRENT_GRADLE, "detekt").buildAndFail())

        assertThat(findings).singleElement().asString().contains("suppressed${names.indexOf("complexity")} has complexity 15")
    }

    @Test
    fun `a project can change the limit of DecisionComplexMethod`() {
        writeProject(source = complexFunction("complex"))
        write(
            "config/lint-overrides.yml",
            """
            futured:
              DecisionComplexMethod:
                allowedComplexity: 15
            """.trimIndent(),
        )

        runner(CURRENT_GRADLE, "detekt").build()
    }

    @Test
    fun `a project can switch back to detekt's CyclomaticComplexMethod`() {
        writeProject(source = complexFunction("complex"))
        write(
            "config/lint-overrides.yml",
            """
            complexity:
              CyclomaticComplexMethod:
                active: true
            futured:
              DecisionComplexMethod:
                active: false
            """.trimIndent(),
        )

        val findings = complexityFindings(runner(CURRENT_GRADLE, "detekt").buildAndFail())

        assertThat(findings).singleElement().asString().contains("The function complex ", "[CyclomaticComplexMethod]")
    }

    @ParameterizedTest
    @ValueSource(strings = [OLDEST_GRADLE, CURRENT_GRADLE])
    fun `detekt runs the rules that need type resolution and reports each finding once`(gradleVersion: String) {
        writeProject(source = TYPE_RESOLUTION_SOURCE)

        val result = runner(gradleVersion, "detekt", CONFIGURATION_CACHE).buildAndFail()

        assertThat(result.output).contains("Task :detektMain FAILED")
        val findings = result.output.lines().filter { it.startsWith("e: ") }
        assertThat(findings.map { it.substringAfterLast('[') }).containsExactlyInAnyOrder(
            "UnusedImport]",
            "UnusedPrivateProperty]",
            "UnusedPrivateFunction]",
            "LongParameterList]",
            "MagicNumber]",
        )
        assertThat(projectDir.resolve("build/reports/detekt/merged.xml").readText()).contains("UnusedImport")
    }

    @Test
    fun `detekt skips code generated into the build folder`() {
        writeProject(source = CLEAN_SOURCE)
        // BuildKonfig writes to build/buildkonfig, KSP and moko-resources to build/generated.
        projectDir.resolve("build.gradle.kts").appendText(
            """

            kotlin.sourceSets.main { kotlin.srcDir("build/buildkonfig") }

            """.trimIndent(),
        )
        write("build/buildkonfig/Constants.kt", "fun scale(value: Int): Int = value * 4242")

        runner(CURRENT_GRADLE, "detekt").build()
    }

    @Test
    fun `a baseline written by detektBaseline hides the existing findings`() {
        writeProject(source = "$TYPE_RESOLUTION_SOURCE\n\n$USE_CASE_SOURCE")
        write("src/demo/kotlin/Demo.kt", "fun demo(value: Int): Int = value * 4242")

        runner(CURRENT_GRADLE, "detektBaseline").build()
        runner(CURRENT_GRADLE, "detekt").build()

        // src/demo is in no compilation, so only the plain detekt task checks it.
        assertThat(projectDir.resolve("config/detekt-baseline/$PROJECT_NAME.xml").readText())
            .contains("Demo.kt").doesNotContain("UseCaseShape")
        assertThat(projectDir.resolve("config/detekt-baseline/$PROJECT_NAME-main.xml").readText())
            .contains("UseCaseShape", "UnusedImport").doesNotContain("Demo.kt")
    }

    @Test
    fun `a module baseline from before type resolution still hides the findings of the main code`() {
        writeProject(source = USE_CASE_SOURCE)
        runner(CURRENT_GRADLE, "detektBaseline").build()
        // Before, the module had one baseline file, which detektMain reads while it has none of its own.
        val baselines = projectDir.resolve("config/detekt-baseline")
        baselines.resolve("$PROJECT_NAME-main.xml").renameTo(baselines.resolve("$PROJECT_NAME.xml"))

        runner(CURRENT_GRADLE, "detekt").build()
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
    fun `an iOS app that loads the team SwiftLint config passes`() {
        writeProject(source = CLEAN_SOURCE)
        // A snapshot plugin is not on Maven Central, so any parent_config passes, see SwiftlintConfig.
        write("iosApp/.swiftlint.yml", "parent_config: ../swiftlint-config/swiftlint.yml\nstrict: true")

        runner(CURRENT_GRADLE, "check").build()
    }

    @Test
    fun `an iOS app whose Xcode project lacks the Run Script fails until it has it`() {
        writeProject(source = CLEAN_SOURCE)
        write("iosApp/.swiftlint.yml", "parent_config: ../swiftlint-config/swiftlint.yml\nstrict: true")
        write("iosApp/iosApp.xcodeproj/project.pbxproj", """shellScript = "swiftlint";""")

        val failed = runner(CURRENT_GRADLE, "check").buildAndFail()
        write("iosApp/iosApp.xcodeproj/project.pbxproj", """shellScript = "${SwiftlintRunScript.MARKER}\nswiftlint";""")
        runner(CURRENT_GRADLE, "check").build()

        assertThat(failed.output).contains(
            "no Xcode project runs the SwiftLint Run Script from the README",
            "Fix: replace the Xcode build phase that runs SwiftLint with the Run Script from the README",
        )
        assertThat(failed.output).doesNotContain("futuredLintSync and commit")
    }

    @Test
    fun `a project without a Konsist module fails the lint tasks but can still sync`() {
        writeProject(source = CLEAN_SOURCE, konsistModule = false)

        val detekt = runner(CURRENT_GRADLE, "detekt").buildAndFail()
        runner(CURRENT_GRADLE, "futuredLintSync").build()

        assertThat(detekt.output).contains(
            "No module runs the Futured Konsist rules",
            "Fix: add a JVM test module that depends on app.futured.lint:konsist-rules:$version",
        )
    }

    @Test
    fun `Konsist rules left on an old version fail the lint tasks`() {
        writeProject(source = CLEAN_SOURCE, konsistVersion = "0.1.0")

        val detekt = runner(CURRENT_GRADLE, "detekt").buildAndFail()

        assertThat(detekt.output).contains(
            ":konsistTest depends on app.futured.lint:konsist-rules:0.1.0, but app.futured.lint is $version.",
        )
    }

    @ParameterizedTest
    @ValueSource(strings = [OLDEST_GRADLE, CURRENT_GRADLE])
    fun `lintCheck fails while it skips a lint tool, also with the configuration cache`(gradleVersion: String) {
        writeProject(source = CLEAN_SOURCE, lintCheckDependsOn = """"detekt", "ktlintCheck"""")

        val withoutKonsist = runner(gradleVersion, "lintCheck", CONFIGURATION_CACHE).buildAndFail()
        writeProject(source = CLEAN_SOURCE, lintCheckDependsOn = """"detekt", "ktlintCheck", ":konsistTest:test"""")
        runner(gradleVersion, "lintCheck", CONFIGURATION_CACHE).build()
        val reused = runner(gradleVersion, "lintCheck", CONFIGURATION_CACHE).build()
        // Changing the script invalidates the cache, so the check runs again.
        writeProject(source = CLEAN_SOURCE, lintCheckDependsOn = """"ktlintCheck", ":konsistTest:test"""")
        val withoutDetekt = runner(gradleVersion, "lintCheck", CONFIGURATION_CACHE).buildAndFail()

        assertThat(withoutKonsist.output).contains(
            "./gradlew lintCheck skips :konsistTest:test.",
            """dependsOn(":konsistTest:test")""",
        )
        assertThat(reused.output).contains("Reusing configuration cache")
        assertThat(withoutDetekt.output).contains("./gradlew lintCheck skips :detekt.", "`dev.detekt`")
    }

    @Test
    fun `with configure on demand a module's own lint run passes and lintCheck still checks every tool`() {
        writeProject(source = CLEAN_SOURCE, lintCheckDependsOn = """"detekt", "ktlintCheck"""")
        write("gradle.properties", "org.gradle.configureondemand=true")

        // Gradle configures only the root project here, so it can't see :konsistTest.
        runner(CURRENT_GRADLE, ":detekt", ":ktlintCheck").build()
        // A task name without a path configures every project, so lintCheck sees :konsistTest.
        val lintCheck = runner(CURRENT_GRADLE, "lintCheck").buildAndFail()
        writeProject(source = CLEAN_SOURCE, lintCheckDependsOn = """"detekt", "ktlintCheck", ":konsistTest:test"""")
        runner(CURRENT_GRADLE, "lintCheck").build()

        assertThat(lintCheck.output).contains("lintCheck skips :konsistTest:test")
    }

    @Test
    fun `a lint tool left out with -x is not required in lintCheck`() {
        writeProject(source = CLEAN_SOURCE, lintCheckDependsOn = """"ktlintCheck", ":konsistTest:test"""")

        runner(CURRENT_GRADLE, "lintCheck", "-x", "detekt").build()
    }

    @ParameterizedTest
    @ValueSource(strings = [OLDEST_GRADLE, CURRENT_GRADLE])
    fun `lintFormat formats the code, then lintCheck reports what ktlint can't fix`(gradleVersion: String) {
        writeProject(source = "$UNFORMATTED_SOURCE\n\n$TRIGGER_SOURCE", lintCheckDependsOn = ALL_LINT_TASKS)

        // The test publishes no konsist-rules, which the configuration cache would resolve for :konsistTest.
        val result = runner(gradleVersion, "lintFormat", "-x", ":konsistTest:test", CONFIGURATION_CACHE).buildAndFail()

        assertThat(projectDir.resolve(MAIN_SOURCE).readText()).contains(FORMATTED_SOURCE).doesNotContain(UNFORMATTED_SOURCE)
        // The format work does not fail on the trigger word, so the build reaches ktlintCheck, which does.
        assertThat(result.output).contains("Execution failed for task ':ktlintMainSourceSetCheck'")
        assertThat(projectDir.resolve(KTLINT_REPORT).readText()).contains("futured:no-secret-trigger-word")
    }

    @Test
    fun `lintFormat formats before any lint tool reads the code`() {
        writeProject(source = UNFORMATTED_SOURCE, lintCheckDependsOn = ALL_LINT_TASKS)

        val plan = runner(CURRENT_GRADLE, "lintFormat", "--dry-run").build().output.lines()
        runner(CURRENT_GRADLE, "lintFormat").build()

        val format = plan.indexOfFirst { it.startsWith(":runKtlintFormatOverMainSourceSet ") }
        assertThat(format).isNotNegative()
        listOf(":detekt ", ":runKtlintCheckOverMainSourceSet ", ":konsistTest:test ", ":lintCheck ").forEach { task ->
            assertThat(plan.indexOfFirst { it.startsWith(task) }).describedAs(task).isGreaterThan(format)
        }
        assertThat(projectDir.resolve(MAIN_SOURCE).readText()).contains(FORMATTED_SOURCE)
    }

    @Test
    fun `without lintCheck lintFormat only formats`() {
        writeProject(source = USE_CASE_SOURCE.replace("class LoginCase", "class  LoginCase"))

        val result = runner(CURRENT_GRADLE, "lintFormat").build()

        assertThat(projectDir.resolve(MAIN_SOURCE).readText()).contains("class LoginCase :")
        assertThat(result.output).doesNotContain(":detekt")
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

    /**
     * A one-module project with the plugin. [konsistModule] adds `:konsistTest`, which declares konsist-rules
     * in [konsistVersion]:
     * the plugin requires such a module, and it has no test class, so its tests don't run.
     * [lintCheckDependsOn] adds the template's `lintCheck` task with these dependencies.
     */
    private fun writeProject(
        source: String,
        sourcePath: String = MAIN_SOURCE,
        pluginsBefore: String = "",
        konsistModule: Boolean = true,
        konsistVersion: String = version,
        lintCheckDependsOn: String? = null,
    ) {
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
            ${if (konsistModule) """include(":konsistTest")""" else ""}
            """.trimIndent().trimEnd(),
        )
        if (konsistModule) {
            write(
                "konsistTest/build.gradle.kts",
                """
                plugins {
                    kotlin("jvm")
                }

                dependencies {
                    testImplementation("app.futured.lint:konsist-rules:$konsistVersion")
                }
                """.trimIndent(),
            )
        }
        // ktlint checks this script too, so it has no blank line when there is no extra plugin.
        val plugins = listOf("""kotlin("jvm") version "$OLDEST_KOTLIN"""", pluginsBefore, """id("app.futured.lint") version "$version"""")
            .filter { it.isNotEmpty() }
            .joinToString(separator = "\n", prefix = "plugins {\n", postfix = "\n}") { "    $it" }
        val lintCheck = lintCheckDependsOn?.let {
            """


            tasks.register("lintCheck") {
                dependsOn($it)
            }
            """.trimIndent()
        }.orEmpty()
        write("build.gradle.kts", plugins + lintCheck)
        write(".editorconfig", EditorconfigBlock.sync(null, File(teamEditorconfig).readText()).trimEnd())
        write(sourcePath, source)
    }

    /** One more `if` than the default limit of 14 allows, because the function itself counts as one. */
    private fun complexFunction(name: String) = "fun $name(value: Int) {\n${"    if (value == 1) value.inc()\n".repeat(14)}}"

    /** The findings of both complexity rules, as detekt prints them in the build output. */
    private fun complexityFindings(result: BuildResult): List<String> =
        result.output.lines().filter { it.startsWith("e: ") && it.endsWith("ComplexMethod]") }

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
        const val CONFIGURATION_CACHE = "--configuration-cache"
        const val KTLINT_REPORT = "build/reports/ktlint/ktlintMainSourceSetCheck/ktlintMainSourceSetCheck.txt"

        // Split in two so this file does not trigger the ktlint test rule itself.
        const val TRIGGER_WORD = "SECRET_LINT_" + "TRIGGERING_WORD"
        const val CLEAN_SOURCE = "fun main() = Unit"
        const val MAIN_SOURCE = "src/main/kotlin/Main.kt"
        const val ALL_LINT_TASKS = """"detekt", "ktlintCheck", ":konsistTest:test""""

        // ktlint fixes the extra spaces.
        const val UNFORMATTED_SOURCE = "fun greet()  =  Unit"
        const val FORMATTED_SOURCE = "fun greet() = Unit"

        // LoginCase breaks the Futured detekt rule UseCaseShape: a use case named without the UseCase suffix.
        val USE_CASE_SOURCE = """
            interface UseCase<A, T>

            class LoginCase : UseCase<Unit, Unit>
        """.trimIndent()

        // Four findings only a task with type resolution reports, and MagicNumber, which every task reports.
        val TYPE_RESOLUTION_SOURCE = """
            import kotlin.math.abs

            class TypeResolutionProbe {
                private val unused = 1

                fun many(a: Int, b: Int, c: Int, d: Int, e: Int, f: Int, g: Int) = a + b + c + d + e + f + g * 4242

                private fun unusedFunction() = Unit
            }
        """.trimIndent()

        val TRIGGER_SOURCE = """
            fun main() {
                val text = "$TRIGGER_WORD"
                check(text.isNotEmpty())
            }
        """.trimIndent()

        val version: String = System.getProperty("futuredLint.version")
        val teamEditorconfig: String = System.getProperty("futuredLint.teamEditorconfig")
    }
}
