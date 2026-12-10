package app.futured.lint.gradle

import dev.detekt.gradle.Detekt
import dev.detekt.gradle.DetektCreateBaselineTask
import dev.detekt.gradle.extensions.DetektExtension
import dev.detekt.gradle.report.ReportMergeTask
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.tasks.TaskProvider
import org.jlleitschuh.gradle.ktlint.KtlintExtension
import org.jlleitschuh.gradle.ktlint.reporter.ReporterType
import java.util.Properties

/**
 * Applies the Futured lint setup to one Kotlin module: detekt 2 with the team config and the `futured` rule set,
 * and ktlint with the `futured` rule set. Every finding fails the build.
 * Apply it in the project's lint convention plugin, so every module gets it.
 *
 * A project changes the team detekt config only in `config/lint-overrides.yml`, which detekt reads after it.
 * ktlint reads its config from the project's `.editorconfig`, which `scripts/install.sh` fills.
 */
class FuturedLintPlugin : Plugin<Project> {

    override fun apply(project: Project) {
        project.plugins.withId(LEGACY_DETEKT_PLUGIN_ID) {
            throw GradleException(
                "${project.path} applies $LEGACY_DETEKT_PLUGIN_ID together with app.futured.lint. " +
                    "Why: app.futured.lint runs detekt 2 (dev.detekt), and the Futured rules do not load in detekt 1. " +
                    "Fix: remove $LEGACY_DETEKT_PLUGIN_ID and its config from the build.",
            )
        }
        val oldConfig = project.rootProject.layout.projectDirectory.file(OLD_CONFIG_PATH).asFile
        if (oldConfig.exists()) {
            throw GradleException(
                "app.futured.lint found $OLD_CONFIG_PATH. " +
                    "Why: the team detekt config now comes from the plugin, and detekt would ignore this file. " +
                    "Fix: move the project's changes to $OVERRIDES_PATH, each with the reason, and delete $OLD_CONFIG_PATH.",
            )
        }
        project.pluginManager.apply("dev.detekt")
        project.pluginManager.apply("org.jlleitschuh.gradle.ktlint")

        val versions = loadVersions()
        project.configureDetekt(versions)
        project.configureKtlint(versions)
    }

    private fun Project.configureDetekt(versions: FuturedLintVersions) {
        val teamConfig = configurations.create("futuredDetektConfig") {
            it.isCanBeConsumed = false
            it.isCanBeResolved = true
            it.description = "The Futured team detekt config file."
        }
        dependencies.add(teamConfig.name, versions.artifact("detekt-config", extension = "yml"))
        dependencies.add("detektPlugins", versions.artifact("detekt-rules"))

        val overrides = rootProject.layout.projectDirectory.file(OVERRIDES_PATH)
        extensions.configure(DetektExtension::class.java) { detekt ->
            detekt.ignoreFailures.set(false)
            detekt.buildUponDefaultConfig.set(true)
            detekt.source.setFrom(SOURCE_DIRS.map { file(it) })
            detekt.config.setFrom(teamConfig)
            if (overrides.asFile.exists()) detekt.config.from(overrides)
            // One file per module, because `detektBaseline` overwrites its target. A missing file means no baseline.
            detekt.baseline.set(rootProject.layout.projectDirectory.file("$BASELINE_DIR/${baselineName()}.xml"))
        }

        tasks.withType(Detekt::class.java).configureEach { task ->
            // The per-source-set tasks take their sources from the source set, which includes generated code
            // (moko-resources' MR.kt, KSP output). Matched on the absolute path,
            // because each generated directory is a source root of its own.
            task.exclude { it.file.invariantSeparatorsPath.contains(GENERATED_DIR) }
            task.reports { reports ->
                reports.checkstyle.required.set(true)
                reports.html.required.set(true)
                reports.sarif.required.set(false)
                reports.markdown.required.set(false)
            }
        }
        tasks.withType(DetektCreateBaselineTask::class.java).configureEach { task ->
            task.exclude { it.file.invariantSeparatorsPath.contains(GENERATED_DIR) }
        }

        // Only the plain `detekt` task gates the build: it runs without type resolution, on every source set.
        val merge = rootReportMergeTask()
        val detektTask = tasks.named("detekt", Detekt::class.java)
        detektTask.configure { it.finalizedBy(merge) }
        merge.configure { task ->
            (task.property("input") as ConfigurableFileCollection)
                .from(detektTask.map { it.reports.checkstyle.outputLocation })
        }
    }

    /** `shared-ui` for the module `:shared:ui`, and the project name for a single-module build. */
    private fun Project.baselineName(): String =
        if (this == rootProject) name else path.removePrefix(":").replace(':', '-')

    /**
     * The root `detektReportMerge` task writes `build/reports/detekt/merged.xml`, which Danger reads.
     *
     * The first module registers it. The others reach it untyped: when the plugin comes from a convention
     * plugin, each module loads it in its own classloader, so `ReportMergeTask` is a different class there.
     */
    private fun Project.rootReportMergeTask(): TaskProvider<Task> {
        val root = rootProject
        if (REPORT_MERGE_TASK !in root.tasks.names) {
            root.tasks.register(REPORT_MERGE_TASK, ReportMergeTask::class.java) { task ->
                task.output.set(root.layout.buildDirectory.file("reports/detekt/merged.xml"))
            }
        }
        return root.tasks.named(REPORT_MERGE_TASK)
    }

    private fun Project.configureKtlint(versions: FuturedLintVersions) {
        dependencies.add("ktlintRuleset", versions.artifact("ktlint-rules"))
        extensions.configure(KtlintExtension::class.java) { ktlint ->
            ktlint.version.set(versions.ktlint)
            ktlint.ignoreFailures.set(false)
            ktlint.outputToConsole.set(true)
            ktlint.reporters { reporters ->
                reporters.reporter(ReporterType.PLAIN)
                reporters.reporter(ReporterType.CHECKSTYLE)
            }
        }

        // ktlint-gradle ignores its own filters and checks KSP output, so the generated code has to exist first.
        // https://github.com/JLLeitschuh/ktlint-gradle/issues/724, /746 and /751
        tasks.matching {
            it.name == "runKtlintCheckOverCommonMainSourceSet" || it.name == "runKtlintFormatOverCommonMainSourceSet"
        }.configureEach { task ->
            task.dependsOn(tasks.matching { it.name == "kspCommonMainKotlinMetadata" })
        }
    }

    private fun loadVersions(): FuturedLintVersions {
        val resource = checkNotNull(javaClass.getResource("versions.properties")) {
            "app.futured.lint is missing its versions.properties resource"
        }
        val properties = Properties().apply { resource.openStream().use(::load) }
        return FuturedLintVersions(
            group = properties.getProperty("group"),
            version = properties.getProperty("version"),
            ktlint = properties.getProperty("ktlint"),
        )
    }

    private companion object {
        const val LEGACY_DETEKT_PLUGIN_ID = "io.gitlab.arturbosch.detekt"
        const val REPORT_MERGE_TASK = "detektReportMerge"
        const val OVERRIDES_PATH = "config/lint-overrides.yml"
        const val OLD_CONFIG_PATH = "config/detekt.yml"
        const val BASELINE_DIR = "config/detekt-baseline"
        const val GENERATED_DIR = "/build/generated/"
        val SOURCE_DIRS = listOf(
            "src/main/kotlin",
            "src/commonMain/kotlin",
            "src/jvmMain/kotlin",
            "src/androidMain/kotlin",
            "src/appleMain/kotlin",
            "src/iosMain/kotlin",
        )
    }
}

/** The versions the plugin was released with. The rule artifacts always match the plugin version. */
private class FuturedLintVersions(
    val group: String,
    val version: String,
    val ktlint: String,
) {
    fun artifact(name: String, extension: String? = null): String =
        "$group:$name:$version" + extension?.let { "@$it" }.orEmpty()
}
