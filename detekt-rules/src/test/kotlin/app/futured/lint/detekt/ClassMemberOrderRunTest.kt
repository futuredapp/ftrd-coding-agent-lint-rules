package app.futured.lint.detekt

import dev.detekt.api.Config
import dev.detekt.api.Issue
import dev.detekt.api.RequiresAnalysisApi
import dev.detekt.rules.complexity.LongParameterList
import dev.detekt.tooling.api.AnalysisMode
import dev.detekt.tooling.api.DetektProvider
import dev.detekt.tooling.api.spec.ProcessingSpec
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource
import java.io.File
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.createParentDirectories
import kotlin.io.path.writeText

/**
 * Runs the real detekt engine with the shipped `config/config.yml` and the team config, as the Gradle tasks do:
 * `detektMain` in [AnalysisMode.Full] with the classpath, and the plain `detekt` task, which checks `iosMain`, in [AnalysisMode.Light].
 */
class ClassMemberOrderRunTest {

    @TempDir
    lateinit var project: Path

    @ParameterizedTest
    @EnumSource(AnalysisMode::class)
    fun `runs in both modes, and only the mode with types knows the owner of an override`(mode: AnalysisMode) {
        file(
            "src/iosMain/kotlin/Own.kt",
            """
            class Own {
                private fun help() = 1
                fun play() = help()
            }
        """,
        )
        file(
            "src/iosMain/kotlin/Inherited.kt",
            """
                class Inherited : AbstractIterator<Int>() {
                    private fun help() = done()
                    public override fun computeNext() = help()
                }
            """,
        )

        val expected = if (mode == AnalysisMode.Full) listOf("Inherited.kt", "Own.kt") else listOf("Own.kt")
        assertThat(run(mode).map { it.location.path.fileName.toString() }.sorted()).isEqualTo(expected)
    }

    @Test
    fun `the light mode drops a rule marked RequiresAnalysisApi, so this rule must not be one`() {
        val parameters = ('a'..'j').joinToString { "$it: Int" }
        file("src/iosMain/kotlin/A.kt", "fun call($parameters) = Unit")

        assertThat(LongParameterList(Config.empty)).isInstanceOf(RequiresAnalysisApi::class.java)
        assertThat(run(AnalysisMode.Full, rule = "LongParameterList")).hasSize(1)
        assertThat(run(AnalysisMode.Light, rule = "LongParameterList")).isEmpty()
        assertThat(ClassMemberOrder(Config.empty)).isNotInstanceOf(RequiresAnalysisApi::class.java)
    }

    @Test
    fun `skips tests, generated code, scaffolds and scripts`() {
        val folders = listOf(
            "test", "androidTest", "commonTest", "jvmTest", "androidUnitTest", "androidInstrumentedTest", "androidHostTest",
            "jsTest", "webTest", "iosTest", "iosSimulatorArm64Test", "iosArm64Test", "nativeTest", "wasmJsTest", "androidDeviceTest",
            "testDebug", "testFixtures", "androidTestDebug", "screenshotTestDebug", "integrationTests",
        )
        file("shared/feature/src/iosX64Test/kotlin/A.kt", BROKEN)
        folders.forEach { file("src/$it/kotlin/A.kt", BROKEN) }
        file("build/generated/ksp/A.kt", BROKEN)
        file("src/commonMain/kotlin/ui/_template/A.kt", BROKEN)
        file("src/commonMain/kotlin/A.kts", BROKEN)
        assertThat(run()).isEmpty()

        listOf("main", "commonMain", "androidMain", "iosMain").forEach { file("src/$it/kotlin/$it/A.kt", "package $it\n$BROKEN") }
        assertThat(run()).hasSize(4)
    }

    @Test
    fun `checks production code in a package, module or source set whose name only looks like a test`() {
        val paths = listOf(
            "src/commonMain/kotlin/com/example/test/A.kt",
            "src/commonMain/kotlin/com/example/commonTest/B.kt",
            "test/src/main/kotlin/C.kt",
            "loadTest/src/main/kotlin/D.kt",
            "src/testflight/kotlin/E.kt",
            "src/latestMain/kotlin/F.kt",
        )
        paths.forEach { file(it, "package p${it.length}\n$BROKEN") }

        assertThat(run().map { it.location.path.fileName.toString() }.sorted())
            .containsExactly("A.kt", "B.kt", "C.kt", "D.kt", "E.kt", "F.kt")
    }

    @Test
    fun `reads the use case contracts from the futured rule set, for every rule that needs them`() {
        val code = """
            package other
            interface Command { fun execute() }
            class Delete : Command {
                private fun help() = Unit
                override fun execute() = help()
            }
        """.trimIndent()
        file("src/main/kotlin/Delete.kt", code)

        assertThat(run()).isEmpty()
        val issue = run(overrides = "futured:\n  useCaseContracts: ['*.other.Command', 'other.Command']").single()
        assertThat(issue.message).startsWith("`execute()` is not the first function of the use case `Delete`.")
    }

    @Test
    fun `a contract that is only a simple name fails the run and says how to write it`() {
        file("src/main/kotlin/A.kt", "class A {\n    val x = 1\n}")

        assertThatThrownBy { run(overrides = "futured:\n  useCaseContracts: ['UseCase']") }
            .hasStackTraceContaining("'UseCase' in futured > useCaseContracts is not valid.")
    }

    @ParameterizedTest
    @ValueSource(
        strings = ["checkInitialization", "checkFunctionOrder", "checkTypePlacement", "checkOverloads", "checkUseCaseEntryPoint"],
    )
    fun `an override in a config file switches one part of the order off`(switch: String) {
        val code = """
            package com.example.core.usecase
            interface UseCase { fun execute() }
            class Initialization { fun load() = 1; val a = 1 }
            class Functions { private fun help() = 1; fun load() = help() }
            class Types { companion object; class Args }
            class Overloads { fun load() = 1; fun find() = 1; fun load(id: Int) = id }
            class EntryPoint : UseCase { fun help() = Unit; override fun execute() = help() }
        """.trimIndent()
        file("src/main/kotlin/A.kt", code)

        assertThat(run()).hasSize(5)
        val left = run(overrides = "futured:\n  ClassMemberOrder:\n    $switch: false")
        assertThat(left).hasSize(4).noneMatch { ".${switch.removePrefix("check").take(5)}" in it.location.toString() + it.entity.signature }
    }

    @Test
    fun `respects Suppress on the member, the class and, for a marker, the class`() {
        file(
            "src/main/kotlin/A.kt",
            """
                class A {
                    @Suppress("ClassMemberOrder")
                    private fun help() = 1
                    fun load() = help()
                }

                @Suppress("ClassMemberOrder")
                class B {
                    // region
                    private fun help() = 1
                    fun load() = help()
                }
            """.trimIndent(),
        )

        assertThat(run()).isEmpty()
    }

    private fun file(path: String, code: String) = project.resolve(path).createParentDirectories().writeText(code)

    private fun run(mode: AnalysisMode = AnalysisMode.Full, rule: String = "ClassMemberOrder", overrides: String? = null): List<Issue> {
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
                val teamConfig = Path(System.getProperty("teamDetektConfig"))
                configPaths =
                    listOfNotNull(teamConfig, overrides?.let { text -> project.resolve("overrides.yml").also { it.writeText(text) } })
            }
            extensions { fromClassloader { javaClass.classLoader } }
        }
        val result = DetektProvider.load().get(spec).run()
        result.error?.takeIf { it::class.simpleName != "IssuesFound" }?.let { throw it }
        return checkNotNull(result.container).issues.filter { it.ruleInstance.id == rule }
    }

    private companion object {
        const val BROKEN = """
            class A {
                private fun help() = 1
                fun load() = help()
            }
        """
    }
}
