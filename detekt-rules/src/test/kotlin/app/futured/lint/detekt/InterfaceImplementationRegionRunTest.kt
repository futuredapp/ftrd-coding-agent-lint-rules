package app.futured.lint.detekt

import dev.detekt.api.Config
import dev.detekt.api.Issue
import dev.detekt.api.RequiresAnalysisApi
import dev.detekt.api.Severity
import dev.detekt.tooling.api.AnalysisMode
import dev.detekt.tooling.api.DetektProvider
import dev.detekt.tooling.api.spec.ProcessingSpec
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.createParentDirectories
import kotlin.io.path.writeText

/**
 * Runs the real detekt engine with the shipped `config/config.yml` and the team config, as the Gradle tasks do:
 * `detektMain` in [AnalysisMode.Full] with the classpath, and the plain `detekt` task, which checks `iosMain`, in [AnalysisMode.Light].
 */
class InterfaceImplementationRegionRunTest {

    @TempDir
    lateinit var project: Path

    /** The JDK is visible in both modes, the Kotlin library only in the full one. */
    @Test
    fun `runs in both modes, and only the mode with types knows the owner of an override from a library`() {
        file(
            "src/iosMain/kotlin/Library.kt",
            """
            class Library : Sequence<Int> {
                override fun iterator() = listOf(1).iterator()
            }
        """,
        )
        file(
            "src/iosMain/kotlin/Contract.kt",
            """
            interface Contract {
                fun start()
            }
        """,
        )
        file(
            "src/iosMain/kotlin/Own.kt",
            """
            class Own : Contract {
                override fun start() = Unit
            }
        """,
        )
        file(
            "src/iosMain/kotlin/Structure.kt",
            """
                class Structure : Sequence<Int> {
                    // region Sequence
                    override fun iterator() = listOf(1).iterator()
                    fun load() = 1
                    // endregion
                }
            """.trimIndent(),
        )

        assertThat(fileNames(run(AnalysisMode.Full))).containsExactly("Library.kt", "Own.kt", "Structure.kt")
        assertThat(fileNames(run(AnalysisMode.Light))).containsExactly("Own.kt", "Structure.kt")
        // The light mode would drop it.
        assertThat(InterfaceImplementationRegion(Config.empty)).isNotInstanceOf(RequiresAnalysisApi::class.java)
    }

    @Test
    fun `is an error, skips what the other layout rule skips and checks production source sets`() {
        val skipped = listOf(
            "src/test/kotlin/A.kt",
            "src/commonTest/kotlin/A.kt",
            "src/iosSimulatorArm64Test/kotlin/A.kt",
            "src/testFixtures/kotlin/A.kt",
            "src/androidTestDebug/kotlin/A.kt",
            "build/generated/ksp/A.kt",
            "src/commonMain/kotlin/ui/_template/A.kt",
            "src/main/kotlin/A.kts",
        )
        skipped.forEach { file(it, BROKEN) }
        assertThat(run()).isEmpty()

        listOf("main", "commonMain", "iosMain").forEach {
            file(
                "src/$it/kotlin/$it/A.kt",
                """
            package $it

            $BROKEN
        """,
            )
        }
        assertThat(run()).hasSize(3).allMatch { it.severity == Severity.Error }
    }

    @Test
    fun `reads the use case contracts from the futured rule set`() {
        val code = """
            package other

            interface Command {
                fun execute()
            }

            class Delete : Command {
                override fun execute() = Unit
            }
        """.trimIndent()
        file("src/main/kotlin/Delete.kt", code)

        assertThat(run()).hasSize(1)
        assertThat(run(overrides = "futured:\n  useCaseContracts: ['*.other.Command', 'other.Command']")).isEmpty()
    }

    @Test
    fun `an override file switches one check off and keeps the others`() {
        file(
            "src/main/kotlin/A.kt",
            """
                interface One { fun a(); fun b() }
                interface Two { fun c() }
                interface Three { fun d() }

                class A : One, Two, Three {
                    // region Two
                    override fun c() = Unit
                    // endregion
                    // region One
                    override fun b() = Unit
                    override fun a() = Unit
                    // endregion
                    override fun d() = Unit
                }
            """.trimIndent(),
        )
        fun kinds(vararg off: String): List<String> {
            val overrides = off.joinToString("") { "\n    $it: false" }
            return run(overrides = if (off.isEmpty()) null else "futured:\n  InterfaceImplementationRegion:$overrides")
                .map { it.message }.map { message ->
                    when {
                        "outside a region of that interface" in message -> "missing"
                        "breaks the order of `One`" in message -> "functions"
                        "breaks the order of the interfaces" in message -> "regions"
                        else -> message
                    }
                }.sorted()
        }

        assertThat(kinds()).containsExactly("functions", "missing", "regions")
        assertThat(kinds("requireRegions")).containsExactly("functions", "regions")
        assertThat(kinds("checkFunctionOrder")).containsExactly("missing", "regions")
        assertThat(kinds("checkRegionOrder")).containsExactly("functions", "missing")
        assertThat(kinds("requireRegions", "checkFunctionOrder", "checkRegionOrder")).isEmpty()
    }

    @Test
    fun `respects Suppress on the function of the finding and on the class`() {
        file(
            "src/main/kotlin/A.kt",
            """
                class A : AutoCloseable {
                    @Suppress("InterfaceImplementationRegion")
                    override fun close() = Unit
                }

                @Suppress("InterfaceImplementationRegion")
                class B : AutoCloseable {
                    // region Work
                    override fun close() = Unit
                    // endregion
                }
            """.trimIndent(),
        )

        assertThat(run()).isEmpty()
    }

    @Test
    fun `a malformed marker is one finding of ClassMemberOrder and none of this rule`() {
        file(
            "src/main/kotlin/A.kt",
            """
            class A : AutoCloseable {
                // region AutoCloseable
                override fun close() = Unit
            }
        """,
        )

        assertThat(run()).isEmpty()
        assertThat(run(rule = "ClassMemberOrder")).hasSize(1)
    }

    private fun file(path: String, code: String) = project.resolve(path).createParentDirectories().writeText(code)

    private fun fileNames(issues: List<Issue>) = issues.map { it.location.path.fileName.toString() }.sorted()

    private fun run(
        mode: AnalysisMode = AnalysisMode.Full,
        rule: String = "InterfaceImplementationRegion",
        overrides: String? = null,
    ): List<Issue> {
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
                val overrideFile = overrides?.let { text -> project.resolve("overrides.yml").also { it.writeText(text) } }
                configPaths = listOfNotNull(Path(System.getProperty("teamDetektConfig")), overrideFile)
            }
            extensions { fromClassloader { javaClass.classLoader } }
        }
        val result = DetektProvider.load().get(spec).run()
        result.error?.takeIf { it::class.simpleName != "IssuesFound" }?.let { throw it }
        return checkNotNull(result.container).issues.filter { it.ruleInstance.id == rule }
    }

    private companion object {
        const val BROKEN = """
            class A : AutoCloseable {
                override fun close() = Unit
            }
        """
    }
}
