package app.futured.lint.gradle

/**
 * Makes sure a lint run includes every lint tool, so none drops out unnoticed:
 * a deleted line in `lintCheck` or a wrong plugin id would otherwise leave the build green with a tool skipped.
 *
 * Whenever `futuredLintCheck` runs, the project must have a module that runs the Futured Konsist rules.
 * When `lintCheck` runs too, it must include `detekt` and `ktlintCheck` of every module with the plugin
 * and the `test` task of every Konsist module.
 * A task left out with `-x` on the command line is not required.
 *
 * It works on task and project paths only, so it needs no Gradle API and is tested as plain code.
 */
internal object LintGate {

    /** The template's task that runs every lint tool, and what the CI runs. */
    const val TASK_NAME = "lintCheck"

    /** The artifact a Konsist module depends on to run the Futured rules. */
    const val KONSIST_ARTIFACT = "konsist-rules"

    private const val README = "https://github.com/futuredapp/ftrd-coding-agent-lint-rules#3-konsist"

    /**
     * The problems of one build, empty when there is none.
     *
     * @param tasksToRun paths of the tasks the build runs.
     * @param excluded task names and paths given with `-x`.
     * @param lintModules paths of the projects that apply the plugin.
     * @param konsistModules paths of the projects that depend on [KONSIST_ARTIFACT].
     */
    fun problems(
        tasksToRun: Set<String>,
        excluded: Collection<String>,
        lintModules: Collection<String>,
        konsistModules: Collection<String>,
        group: String,
        version: String,
    ): List<String> {
        if (taskPath(ROOT, CHECK_TASK_NAME) !in tasksToRun) return emptyList()
        val problems = mutableListOf<String>()
        if (konsistModules.isEmpty()) problems += missingKonsistModule(group, version)
        if (taskPath(ROOT, TASK_NAME) in tasksToRun) {
            val required = lintModules.flatMap { listOf(taskPath(it, DETEKT), taskPath(it, KTLINT)) } +
                konsistModules.map { taskPath(it, TEST) }
            val missing = required.filter { it !in tasksToRun && !it.isExcludedBy(excluded) }
            if (missing.isNotEmpty()) problems += skippedTasks(missing)
        }
        return problems
    }

    private fun missingKonsistModule(group: String, version: String) =
        "No module runs the Futured Konsist rules. " +
            "Why: they are JUnit tests, so app.futured.lint can't run them; they run in the project's own test module. " +
            "Fix: add a JVM test module that depends on $group:$KONSIST_ARTIFACT:$version " +
            "with `class ArchitectureTest : FuturedArchitectureTests()`, see $README."

    private fun skippedTasks(missing: List<String>): String {
        val fixes = buildList {
            missing.filter { it.endsWith(":$TEST") }.forEach {
                add("""for Konsist add `tasks.named("$TASK_NAME") { dependsOn("$it") }` to the root build.gradle.kts""")
            }
            val pluginIds = buildList {
                if (missing.any { it.endsWith(":$DETEKT") }) add("`dev.detekt` for detekt, not `io.gitlab.arturbosch.detekt`")
                if (missing.any { it.endsWith(":$KTLINT") }) add("`org.jlleitschuh.gradle.ktlint` for ktlint")
            }
            if (pluginIds.isNotEmpty()) add("a $TASK_NAME that picks modules by plugin id needs ${pluginIds.joinToString(" and ")}")
        }
        return "./gradlew $TASK_NAME skips ${missing.joinToString()}. " +
            "Why: the CI runs $TASK_NAME, so a tool it skips never checks that code. " +
            "Fix: make $TASK_NAME depend on them: ${fixes.joinToString("; ")}. " +
            "To skip one on purpose, run with -x <task>."
    }

    /** `:detekt` in the root project, `:shared:ui:detekt` in a module. */
    private fun taskPath(projectPath: String, task: String) =
        if (projectPath == ROOT) ":$task" else "$projectPath:$task"

    /**
     * `-x detekt` leaves out the task in every project, `-x :app:detekt` (or `app:detekt`) only that one.
     */
    private fun String.isExcludedBy(excluded: Collection<String>) = excluded.any { exclusion ->
        when {
            ':' !in exclusion -> substringAfterLast(':') == exclusion
            exclusion.startsWith(':') -> this == exclusion
            else -> this == ":$exclusion"
        }
    }

    private const val ROOT = ":"
    private const val DETEKT = "detekt"
    private const val KTLINT = "ktlintCheck"
    private const val TEST = "test"
}
