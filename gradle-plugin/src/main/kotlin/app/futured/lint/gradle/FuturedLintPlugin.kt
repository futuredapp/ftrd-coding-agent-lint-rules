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
import org.gradle.api.tasks.testing.Test
import org.jlleitschuh.gradle.ktlint.KtlintExtension
import org.jlleitschuh.gradle.ktlint.reporter.ReporterType
import org.jlleitschuh.gradle.ktlint.tasks.KtLintFormatTask
import java.io.File
import java.util.Properties

/**
 * Applies the Futured lint setup to one Kotlin module: detekt 2 with the team config and the `futured` rule set,
 * and ktlint with the `futured` rule set. Every finding fails the build.
 * Apply it in the project's lint convention plugin, so every module gets it.
 *
 * A project changes the team detekt config only in `config/lint-overrides.yml`, which detekt reads after it.
 * ktlint reads its config from the project's `.editorconfig`, and SwiftLint loads the team config by URL from
 * `iosApp/.swiftlint.yml`. `futuredLintSync` writes both for the plugin version, and `futuredLintCheck`
 * fails `check`, `detekt` and `ktlintCheck` while they differ from it.
 * The build also fails while it runs no Konsist rules, or while `lintCheck` skips a lint tool, see [LintGate].
 * `lintFormat` formats the code with ktlint and then runs `lintCheck`, see [configureLintFormat].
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
        project.configureLintFormat()
        project.configureTeamFiles(versions)
    }

    /**
     * `lintFormat` in the root project formats the Kotlin code of every module with ktlint where it can,
     * then runs `lintCheck` when the project has it. So one command fixes what ktlint can and reports the rest.
     * It runs ktlint's format work and not `ktlintFormat`, which fails on what ktlint can't fix
     * and would stop the build before the checks. `ktlintCheck` reports those findings.
     *
     * Every task that reads the sources waits for the formatting of every module: detekt, the ktlint checks,
     * Android Lint and the tests, because the Konsist test reads the files of the whole repository.
     * None of them is something formatting needs, so the order makes no cycle.
     * The CI runs `lintCheck`, which changes no file.
     */
    private fun Project.configureLintFormat() {
        val root = rootProject
        if (FORMAT_TASK_NAME !in root.tasks.names) {
            root.tasks.register(FORMAT_TASK_NAME) { task ->
                task.group = "formatting"
                task.description = "Formats the Kotlin code with ktlint where it can, then runs lintCheck when the project has it."
                task.dependsOn(root.tasks.named { it == LintGate.TASK_NAME })
            }
            // By name, because each module may load ktlint-gradle in a classloader of its own.
            val formatting = root.allprojects.map { project ->
                project.tasks.named { it.startsWith(KTLINT_FORMAT_TASK_PREFIX) }
            }
            root.allprojects { project ->
                project.tasks.withType(Test::class.java).configureEach { it.mustRunAfter(formatting) }
                project.tasks.named { name -> SOURCE_READING_TASK_PREFIXES.any { name.startsWith(it) } }
                    .configureEach { it.mustRunAfter(formatting) }
            }
        }
        val format = tasks.withType(KtLintFormatTask::class.java)
        root.tasks.named(FORMAT_TASK_NAME).configure { it.dependsOn(format) }
    }

    /**
     * `futuredLintSync` and `futuredLintCheck` live in the root project, because the team files are the project's.
     * The first module registers them, the others reach them by name, as with [rootReportMergeTask].
     */
    private fun Project.configureTeamFiles(versions: FuturedLintVersions) {
        val root = rootProject
        if (CHECK_TASK_NAME !in root.tasks.names) {
            val teamEditorconfig = loadResource("team.editorconfig")
            val configure = { task: FuturedLintTeamFilesTask ->
                task.editorconfig.set(root.layout.projectDirectory.file(EditorconfigBlock.PATH))
                task.swiftlintConfig.set(root.layout.projectDirectory.file(SwiftlintConfig.PATH))
                task.repositoryRoot.set(root.layout.projectDirectory)
                task.teamEditorconfig.set(teamEditorconfig)
                task.lintGroup.set(versions.group)
                task.lintVersion.set(versions.version)
            }
            root.tasks.register(SYNC_TASK_NAME, FuturedLintSyncTask::class.java) { task ->
                configure(task)
                task.group = "formatting"
                task.description = "Writes the Futured team files for this plugin version: .editorconfig and the SwiftLint URL."
            }
            root.tasks.register(CHECK_TASK_NAME, FuturedLintCheckTask::class.java) { task ->
                configure(task)
                task.group = "verification"
                task.description = "Fails while the Futured team files differ from this plugin version."
            }
            root.failWhenLintToolIsSkipped(versions)
        }
        val checkTask = root.tasks.named(CHECK_TASK_NAME)
        tasks.matching { it.name in GATED_TASKS }.configureEach { it.dependsOn(checkTask) }
    }

    /**
     * Fails the build, before any task runs, while a lint run leaves out a tool, see [LintGate].
     * It reads the task graph once it is ready. With the configuration cache, a build that reuses the cache
     * skips this, but any change to a build script, and so to `lintCheck`, invalidates the cache first.
     */
    private fun Project.failWhenLintToolIsSkipped(versions: FuturedLintVersions) {
        val root = this
        gradle.taskGraph.whenReady { graph ->
            val problems = LintGate.problems(
                tasksToRun = graph.allTasks.mapTo(mutableSetOf()) { it.path },
                excluded = gradle.startParameter.excludedTaskNames,
                // By id, because each module may load the plugin in a classloader of its own.
                lintModules = root.allprojects.filter { it.plugins.hasPlugin(PLUGIN_ID) }.map { it.path },
                konsistModules = root.allprojects
                    .mapNotNull { project -> project.konsistRulesVersions(versions.group)?.let { project.path to it } }
                    .toMap(),
                group = versions.group,
                version = versions.version,
                configureOnDemand = gradle.startParameter.isConfigureOnDemand,
            )
            if (problems.isNotEmpty()) throw GradleException(problems.joinToString("\n"))
        }
    }

    /** The versions of konsist-rules this project declares, or null when it doesn't depend on konsist-rules. */
    private fun Project.konsistRulesVersions(group: String): Set<String>? {
        val dependencies = configurations.flatMap { configuration ->
            configuration.dependencies.filter { it.group == group && it.name == LintGate.KONSIST_ARTIFACT }
        }
        return if (dependencies.isEmpty()) null else dependencies.mapNotNullTo(mutableSetOf()) { it.version }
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
            // With type resolution a big module takes minutes on one thread.
            detekt.parallel.set(true)
            detekt.source.setFrom(provider { sourceDirs() })
            detekt.config.setFrom(teamConfig)
            if (overrides.asFile.exists()) detekt.config.from(overrides)
            // One file per module, because `detektBaseline` overwrites its target. A missing file means no baseline.
            detekt.baseline.set(rootProject.layout.projectDirectory.file("$BASELINE_DIR/${baselineName()}.xml"))
        }

        // The per-source-set and compilation tasks take their sources from the source set, which includes generated
        // code: moko-resources' MR.kt, KSP output and BuildKonfig, which writes to build/buildkonfig.
        // Matched on the absolute path, because each generated directory is a source root of its own.
        val buildDir = layout.buildDirectory.get().asFile
        tasks.withType(Detekt::class.java).configureEach { task ->
            task.exclude { it.file.startsWith(buildDir) }
            task.reports { reports ->
                reports.checkstyle.required.set(true)
                reports.html.required.set(true)
                reports.sarif.required.set(false)
                reports.markdown.required.set(false)
            }
        }
        tasks.withType(DetektCreateBaselineTask::class.java).configureEach { task ->
            task.exclude { it.file.startsWith(buildDir) }
        }

        // detekt 2 runs the rules that need type resolution only in its task for a compilation, such as
        // `detektMain` or `detektMainAndroid`. `detekt` runs them, and itself checks only the files none of them
        // checks, such as `iosMain`. They are finalizers, so one run reports every finding, each once.
        val typeResolutionTasks = provider { tasks.withType(Detekt::class.java).filter { it.hasTypeResolution() } }
        val typeResolutionSources = files(typeResolutionTasks.map { tasks -> tasks.map { it.source } })
        val merge = rootReportMergeTask()
        val detektTask = tasks.named("detekt", Detekt::class.java)
        detektTask.configure { task ->
            task.exclude { it.file in typeResolutionSources }
            task.finalizedBy(typeResolutionTasks, merge)
        }
        tasks.named("detektBaseline", DetektCreateBaselineTask::class.java).configure { task ->
            task.exclude { it.file in typeResolutionSources }
            task.dependsOn(typeResolutionTasks.map { tasks -> tasks.map { "detektBaseline" + it.name.removePrefix("detekt") } })
        }
        // Plain paths, so the merge runs also when a detekt task fails. It merges the reports that exist.
        merge.configure { task ->
            (task.property("input") as ConfigurableFileCollection).from(
                provider { (typeResolutionTasks.get() + detektTask.get()).map { it.reports.checkstyle.outputLocation.get().asFile } },
            )
            task.mustRunAfter(typeResolutionTasks, detektTask)
        }
    }

    /**
     * Whether this is detekt's task for a compilation, which has type resolution.
     * In an Android app only the debug variants run, because each variant checks the same code.
     */
    private fun Detekt.hasTypeResolution(): Boolean {
        if (name == "detekt" || name.endsWith("SourceSet")) return false
        val androidApp = project.plugins.hasPlugin("com.android.application") || project.plugins.hasPlugin("com.android.library")
        return !androidApp || name.contains("Debug")
    }

    /**
     * Every `src/<source set>/kotlin` and `src/<source set>/java` folder of the module: main code, tests,
     * flavors and every Kotlin Multiplatform target, also Kotlin that an Android module keeps in `src/main/java`.
     * The folders are listed rather than taken from the source sets, which also hold generated code.
     */
    private fun Project.sourceDirs(): List<File> = file("src").listFiles().orEmpty()
        .flatMap { sourceSet -> SOURCE_DIR_NAMES.map { sourceSet.resolve(it) } }
        .filter { it.isDirectory }
        .sorted()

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
        val properties = Properties().apply { load(loadResource("versions.properties").reader()) }
        return FuturedLintVersions(
            group = properties.getProperty("group"),
            version = properties.getProperty("version"),
            ktlint = properties.getProperty("ktlint"),
        )
    }

    private fun loadResource(name: String): String {
        val resource = checkNotNull(javaClass.getResource(name)) { "app.futured.lint is missing its $name resource" }
        return resource.readText()
    }

    private companion object {
        const val PLUGIN_ID = "app.futured.lint"
        val GATED_TASKS = setOf("check", "detekt", "ktlintCheck")
        const val FORMAT_TASK_NAME = "lintFormat"
        const val KTLINT_FORMAT_TASK_PREFIX = "runKtlintFormatOver"

        /** detekt, ktlint's check work and Android Lint, whose tasks all start with `lint`. */
        val SOURCE_READING_TASK_PREFIXES = listOf("detekt", "runKtlintCheckOver", "lint")
        const val LEGACY_DETEKT_PLUGIN_ID = "io.gitlab.arturbosch.detekt"
        const val REPORT_MERGE_TASK = "detektReportMerge"
        const val OVERRIDES_PATH = "config/lint-overrides.yml"
        const val OLD_CONFIG_PATH = "config/detekt.yml"
        const val BASELINE_DIR = "config/detekt-baseline"
        val SOURCE_DIR_NAMES = listOf("kotlin", "java")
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
