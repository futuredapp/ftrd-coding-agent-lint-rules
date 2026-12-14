package app.futured.lint.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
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

    /** The root of the repository, where the plugin looks for the Xcode projects. */
    @get:Internal
    abstract val repositoryRoot: DirectoryProperty

    /** The team ktlint block, which the plugin carries for its version. */
    @get:Input
    abstract val teamEditorconfig: Property<String>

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
        // Only an iOS app with the team SwiftLint config needs the Run Script.
        val runScriptProblem = swiftlintText?.let {
            SwiftlintRunScript.problem(SwiftlintRunScript.projectFiles(repositoryRoot.get().asFile).map(File::readText))
        }
        problems.addAll(listOfNotNull(runScriptProblem))
        if (problems.isEmpty()) return

        val needsSync = problems.size > listOfNotNull(runScriptProblem).size
        val fixes = buildList {
            if (swiftlintText != null && !swiftlint().canSync(swiftlintText)) add(swiftlintMigration(swiftlint().url))
            if (runScriptProblem != null) add(RUN_SCRIPT_FIX)
            if (needsSync) add((if (isEmpty()) "" else "Then ") + "run ./gradlew $SYNC_TASK_NAME and commit the changes.")
        }.map { it.replaceFirstChar(Char::uppercaseChar) }
        throw GradleException(
            "The Futured team files don't match app.futured.lint ${lintVersion.get()}: ${problems.joinToString("; ")}. " +
                "Why: the team rules in .editorconfig and .swiftlint.yml must be the plugin's, " +
                "so Kotlin and Swift run the same release of the rules" +
                (if (runScriptProblem != null) ", and Xcode must run SwiftLint. " else ". ") +
                "Fix: ${fixes.joinToString(" ").replaceFirstChar(Char::lowercaseChar)}",
        )
    }
}

/** Writes the team block into `.editorconfig` and the plugin version into the SwiftLint config URL. */
@DisableCachingByDefault(because = "Writes files in the project's source tree")
abstract class FuturedLintSyncTask : FuturedLintTeamFilesTask() {

    @TaskAction
    fun sync() {
        val editorconfigFile = editorconfig.get().asFile
        editorconfigFile.writeText(EditorconfigBlock.sync(editorconfigFile.textOrNull(), teamEditorconfig.get()))
        logger.lifecycle("Updated ${EditorconfigBlock.PATH}")

        val swiftlintFile = swiftlintConfig.get().asFile
        val swiftlintText = swiftlintFile.textOrNull() ?: return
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

private val RUN_SCRIPT_FIX =
    "replace the Xcode build phase that runs SwiftLint with the Run Script from the README, " +
        "which starts with `${SwiftlintRunScript.MARKER}`. " +
        "See https://github.com/futuredapp/ftrd-coding-agent-lint-rules#4-swiftlint."

private fun swiftlintMigration(url: String) =
    "start ${SwiftlintConfig.PATH} with `parent_config: $url` and `strict: true`, " +
        "keep only the project's overrides below them, each with the reason, " +
        "and record the existing findings in a SwiftLint baseline. " +
        "See https://github.com/futuredapp/ftrd-coding-agent-lint-rules#4-swiftlint."
