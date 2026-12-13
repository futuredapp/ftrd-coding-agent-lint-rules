package app.futured.lint.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.io.File

/** The team files a project keeps in its repository, and what the plugin version expects in them. */
@DisableCachingByDefault(because = "Reads and writes files in the project's source tree")
abstract class FuturedLintTeamFilesTask : DefaultTask() {

    /** The project's `.editorconfig`. It may not exist yet. */
    @get:Internal
    abstract val editorconfig: RegularFileProperty

    /** The project's `iosApp/.swiftlint.yml`. A project without it has no iOS app to check. */
    @get:Internal
    abstract val swiftlintConfig: RegularFileProperty

    /** The project's `iosApp/swiftlint.sh`. Needed only when the project has `iosApp/.swiftlint.yml`. */
    @get:Internal
    abstract val swiftlintScript: RegularFileProperty

    /** The team ktlint block, which the plugin carries for its version. */
    @get:Input
    abstract val teamEditorconfig: Property<String>

    /** The script that runs the pinned SwiftLint, which the plugin carries for its version. */
    @get:Input
    abstract val teamSwiftlintScript: Property<String>

    /** The Maven group of the plugin and the team config artifacts. */
    @get:Input
    abstract val lintGroup: Property<String>

    /** The plugin version, which the team files must match. */
    @get:Input
    abstract val lintVersion: Property<String>

    internal fun swiftlint() = SwiftlintConfig(lintGroup.get(), lintVersion.get())

    protected fun File.textOrNull(): String? = if (isFile) readText() else null
}

/** Fails the build while the project's team files don't match the plugin version. */
@DisableCachingByDefault(because = "Reads files in the project's source tree")
abstract class FuturedLintCheckTask : FuturedLintTeamFilesTask() {

    @TaskAction
    fun check() {
        val problems = mutableListOf<String>()
        EditorconfigBlock.problem(editorconfig.get().asFile.textOrNull(), teamEditorconfig.get())?.let(problems::add)
        val swiftlintText = swiftlintConfig.get().asFile.textOrNull()
        val swiftlintProblems = swiftlintText?.let(swiftlint()::problems).orEmpty()
        problems += swiftlintProblems
        if (swiftlintText != null) {
            SwiftlintScript.problem(swiftlintScript.get().asFile.textOrNull(), teamSwiftlintScript.get())?.let(problems::add)
        }
        if (problems.isEmpty()) return

        val sync = "run ./gradlew $SYNC_TASK_NAME and commit the changes."
        val fix = if (swiftlintText == null || swiftlint().canSync(swiftlintText)) {
            "Fix: $sync"
        } else {
            "Fix: ${swiftlintMigration(swiftlint().url)} Then $sync"
        }
        throw GradleException(
            "The Futured team files don't match app.futured.lint ${lintVersion.get()}: ${problems.joinToString("; ")}. " +
                "Why: the team rules in .editorconfig and .swiftlint.yml and the SwiftLint version in swiftlint.sh " +
                "must be the plugin's, so Kotlin and Swift run the same release of the rules. $fix",
        )
    }
}

/**
 * Writes the team block into `.editorconfig`, and for an iOS app `iosApp/swiftlint.sh`
 * and the plugin version into the SwiftLint config URL.
 */
@DisableCachingByDefault(because = "Writes files in the project's source tree")
abstract class FuturedLintSyncTask : FuturedLintTeamFilesTask() {

    @TaskAction
    fun sync() {
        val editorconfigFile = editorconfig.get().asFile
        editorconfigFile.writeText(EditorconfigBlock.sync(editorconfigFile.textOrNull(), teamEditorconfig.get()))
        logger.lifecycle("Updated ${EditorconfigBlock.PATH}")

        val swiftlintFile = swiftlintConfig.get().asFile
        val swiftlintText = swiftlintFile.textOrNull() ?: return
        val scriptFile = swiftlintScript.get().asFile
        scriptFile.writeText(teamSwiftlintScript.get())
        scriptFile.setExecutable(true)
        logger.lifecycle("Updated ${SwiftlintScript.PATH}")
        if (!swiftlint().canSync(swiftlintText)) {
            throw GradleException(
                "$SYNC_TASK_NAME updated ${EditorconfigBlock.PATH}, but can't update ${SwiftlintConfig.PATH}: " +
                    "${swiftlint().problems(swiftlintText).joinToString("; ")}. " +
                    "Fix: ${swiftlintMigration(swiftlint().url)} Then run ./gradlew $SYNC_TASK_NAME again.",
            )
        }
        swiftlintFile.writeText(swiftlint().sync(swiftlintText))
        logger.lifecycle("Updated ${SwiftlintConfig.PATH}")
    }
}

internal const val SYNC_TASK_NAME = "futuredLintSync"
internal const val CHECK_TASK_NAME = "futuredLintCheck"

private fun swiftlintMigration(url: String) =
    "start ${SwiftlintConfig.PATH} with `parent_config: $url` and `strict: true`, " +
        "keep only the project's overrides below them, each with the reason, " +
        "and record the existing findings in a SwiftLint baseline. " +
        "See https://github.com/futuredapp/ftrd-coding-agent-lint-rules#4-swiftlint."
