package app.futured.lint.detekt

import dev.detekt.api.Config
import dev.detekt.api.Issue
import dev.detekt.api.RequiresAnalysisApi
import dev.detekt.tooling.api.AnalysisMode
import dev.detekt.tooling.api.DetektProvider
import dev.detekt.tooling.api.spec.ProcessingSpec
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.io.File
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.createParentDirectories
import kotlin.io.path.writeText

/** Runs the real detekt engine with the shipped `config/config.yml` and the team config, see [ClassMemberOrderRunTest]. */
class FileDeclarationOrderRunTest {

    @TempDir
    lateinit var project: Path

    @ParameterizedTest
    @EnumSource(AnalysisMode::class)
    fun `runs in both modes, and only the mode with types knows what a class from a library is`(mode: AnalysisMode) {
        file("src/iosMain/kotlin/Own.ios.kt", BROKEN)
        file("src/iosMain/kotlin/Inherited.kt", "data class Args(val x: Int)\nclass Inherited : AbstractIterator<Int>() { fun a() = 1 }")

        val expected = if (mode == AnalysisMode.Full) listOf("Inherited.kt", "Own.ios.kt") else listOf("Own.ios.kt")
        assertThat(run(mode).map { it.location.path.fileName.toString() }.sorted()).isEqualTo(expected)
        assertThat(FileDeclarationOrder(Config.empty)).isNotInstanceOf(RequiresAnalysisApi::class.java)
    }

    @Test
    fun `skips tests, generated code, scaffolds and scripts, and no production code`() {
        listOf("test", "commonTest", "iosSimulatorArm64Test", "testDebug", "testFixtures", "androidTestDebug", "integrationTests")
            .forEach { file("src/$it/kotlin/A.kt", BROKEN) }
        file("build/generated/ksp/A.kt", BROKEN)
        file("src/commonMain/kotlin/ui/_template/A.kt", BROKEN)
        file("src/commonMain/kotlin/A.kts", BROKEN)
        assertThat(run()).isEmpty()

        listOf("main", "commonMain", "androidMain", "iosMain").forEach { file("src/$it/kotlin/$it/$it.kt", "package $it\n$BROKEN") }
        file("src/commonMain/kotlin/com/example/test/A.kt", "package com.example.test\n$BROKEN")
        assertThat(run()).hasSize(5)
    }

    @ParameterizedTest
    @EnumSource(AnalysisMode::class)
    fun `production code in the platform source set makes a common declaration no preview helper`(mode: AnalysisMode) {
        file("src/commonMain/kotlin/Preview.kt", "package androidx.compose.ui.tooling.preview\nannotation class Preview")
        val code = """
            import androidx.compose.ui.tooling.preview.Preview
            fun load() = help()
            private fun help() = 1
            internal fun sample() = 1
            @Preview fun APreview() = sample()
        """
        file("src/commonMain/kotlin/Text.kt", code)
        file("src/androidMain/kotlin/Other.android.kt", "fun other() = 1")
        assertThat(run(mode)).isEmpty()

        file("src/androidMain/kotlin/Other.android.kt", "fun other() = sample()")
        assertThat(run(mode)).singleElement().matches { "move `help()` below `sample()`" in it.message }
    }

    @Test
    fun `an expect declaration has the users of its actual one`() {
        file("src/commonMain/kotlin/Preview.kt", "package androidx.compose.ui.tooling.preview\nannotation class Preview")
        val code = """
            import androidx.compose.ui.tooling.preview.Preview
            fun load() = help()
            private fun help() = 1
            internal expect fun sample(): Int
            @Preview fun APreview() = sample()
        """
        file("src/commonMain/kotlin/Text.kt", code)
        file("src/androidMain/kotlin/Text.android.kt", "internal actual fun sample(): Int = 1")
        assertThat(run()).isEmpty()

        file("src/androidMain/kotlin/Screen.kt", "fun other() = sample()")
        assertThat(run()).hasSize(1)
    }

    @Test
    fun `reads the use case contracts from the futured rule set`() {
        file("src/main/kotlin/Command.kt", "package other\ninterface Command<T> { fun execute(args: T) }")
        val code = "class Args(val x: Int)\nclass Delete : Command<Args> { override fun execute(args: Args) = Unit }"
        file("src/main/kotlin/Other.kt", "package other\n$code")

        assertThat(run()).isEmpty()
        val messages = run(overrides = "futured:\n  useCaseContracts: ['*.other.Command', 'other.Command']").map { it.message }
        assertThat(messages).hasSize(2)
            .anyMatch { "its main declaration is `Delete`" in it }
            .anyMatch { "move `Args` below `Delete`" in it }
    }

    @Test
    fun `reads each switch from the config`() {
        file("src/main/kotlin/Preview.kt", "package androidx.compose.ui.tooling.preview\nannotation class Preview")
        val code = """
            import androidx.compose.ui.tooling.preview.Preview
            class Search { fun find(args: Args) = Result(1) }
            data class Args(val x: Int)
            private fun help() = 1
            fun load(x: Int) = x
            @Preview fun APreview() = 1
            fun other() = 1
            fun load(x: String) = x
            data class Result(val x: Int)
        """
        file("src/main/kotlin/Helpers.kt", code)
        val switches = listOf("checkFileName", "checkFunctionOrder", "checkOverloads", "checkPreviews")
        fun runWithout(keys: List<String>) =
            run(overrides = "futured:\n  FileDeclarationOrder:\n" + keys.joinToString("\n") { "    $it: false" })

        assertThat(run()).hasSize(5)
        assertThat(switches.map { runWithout(listOf(it)).size }).containsOnly(4)
        assertThat(runWithout(switches)).singleElement().matches { "move `Result` above `help()`" in it.message }
    }

    @Test
    fun `respects Suppress on the declaration and, for a marker, the file`() {
        file(
            "src/main/kotlin/A.kt",
            """
            @Suppress("FileDeclarationOrder")
            data class Args(val x: Int)
            class A
            """,
        )
        file(
            "src/main/kotlin/B.kt",
            """
            @file:Suppress("FileDeclarationOrder")
            // region
            fun b() = 1
            // endregion
        """,
        )

        assertThat(run()).isEmpty()
    }

    private fun file(path: String, code: String) = project.resolve(path).createParentDirectories().writeText(code)

    private fun run(mode: AnalysisMode = AnalysisMode.Full, overrides: String? = null): List<Issue> {
        val spec = ProcessingSpec {
            project {
                basePath = project
                inputPaths = listOf(project)
                analysisMode = mode
            }
            compiler {
                if (mode == AnalysisMode.Full) {
                    classpath = System.getProperty("java.class.path").split(File.pathSeparator).map(::Path)
                        .filter { "kotlin-stdlib" in it.toString() }
                }
            }
            config {
                useDefaultConfig = true
                configPaths = listOfNotNull(
                    Path(System.getProperty("teamDetektConfig")),
                    overrides?.let { text -> project.resolve("overrides.yml").also { it.writeText(text) } },
                )
            }
            extensions { fromClassloader { javaClass.classLoader } }
        }
        val result = DetektProvider.load().get(spec).run()
        result.error?.takeIf { it::class.simpleName != "IssuesFound" }?.let { throw it }
        return checkNotNull(result.container).issues.filter { it.ruleInstance.id == "FileDeclarationOrder" }
    }

    private companion object {
        const val BROKEN = "private fun help() = 1\nfun load() = help()"
    }
}
