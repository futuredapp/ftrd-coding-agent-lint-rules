package app.futured.lint.gradle

import java.io.File

/**
 * The team ktlint block in the project's `.editorconfig`, between marker lines.
 * The project's own sections go below the block; for ktlint the later section wins.
 */
internal object EditorconfigBlock {
    const val BEGIN = "# >>> futured-lint: managed by app.futured.lint (./gradlew futuredLintSync), do not edit inside >>>"
    const val END = "# <<< futured-lint <<<"

    // Also matches the marker of older blocks, which the removed scripts/install.sh wrote.
    private const val BEGIN_PREFIX = "# >>> futured-lint"

    /** Null when the project's `.editorconfig` has the team block unchanged, otherwise the reason. */
    fun problem(current: String?, team: String): String? = when {
        current == null -> "$PATH is missing"
        blockRange(current.lines()) == null -> "$PATH has no Futured block"
        sync(current, team) != current -> "the Futured block in $PATH differs from this plugin version"
        else -> null
    }

    /** The project's `.editorconfig` with the team block replaced, or added first when it has none. */
    fun sync(current: String?, team: String): String {
        val block = listOf(BEGIN) + team.trimEnd().lines() + END
        if (current == null) return block.joinToString("\n", postfix = "\n")
        val lines = current.lines()
        val range = blockRange(lines)
        val result = if (range != null) {
            lines.subList(0, range.first) + block + lines.subList(range.last + 1, lines.size)
        } else {
            // The block sets root = true, so the project's own root line goes.
            val own = lines.filterNot { ROOT.containsMatchIn(it) }
            block + "" + "# Project settings. Sections below override the Futured block above." + own
        }
        return result.joinToString("\n")
    }

    private fun blockRange(lines: List<String>): IntRange? {
        val begin = lines.indexOfFirst { it.startsWith(BEGIN_PREFIX) }.takeIf { it >= 0 }
        val end = begin?.let { (it + 1 until lines.size).firstOrNull { index -> lines[index] == END } }
        return if (begin != null && end != null) begin..end else null
    }

    const val PATH = ".editorconfig"
    private val ROOT = Regex("""^\s*root\s*=""")
}

/**
 * The project's `iosApp/.swiftlint.yml`, which loads the team SwiftLint config from Maven Central by URL.
 * The version in the URL must match the plugin version, so Kotlin and Swift run the same release of the rules.
 */
internal class SwiftlintConfig(
    group: String,
    private val version: String,
) {

    private val groupPath = group.replace('.', '/')
    val url = "https://repo1.maven.org/maven2/$groupPath/swiftlint-config/$version/swiftlint-config-$version.yml"
    private val urlPattern = Regex(
        """https://repo1\.maven\.org/maven2/${Regex.escape(groupPath)}/swiftlint-config/([^/\s"']+)/swiftlint-config-([^/\s"']+)\.yml""",
    )

    /**
     * Null when the file loads the team config at the plugin version, otherwise the reasons.
     * A -SNAPSHOT plugin is not on Maven Central, so neither is its config: then any parent_config passes,
     * which lets this repository's sample load the config straight from the source tree.
     */
    fun problems(content: String): List<String> {
        val problems = mutableListOf<String>()
        val parent = parentConfig(content)
        val versions = parent?.let { urlPattern.find(it) }?.groupValues?.drop(1).orEmpty()
        when {
            parent == null -> problems += "$PATH has no parent_config"

            version.endsWith(SNAPSHOT) -> Unit

            versions.isEmpty() -> problems += "parent_config in $PATH is not the Futured SwiftLint config"

            versions.any { it != version } ->
                problems += "$PATH uses swiftlint-config ${versions.first()}, but the plugin is $version"
        }
        if (!STRICT.containsMatchIn(content)) problems += "$PATH does not set strict: true"
        return problems
    }

    /** True when [sync] can fix every problem, that is only the version in the URL is wrong. */
    fun canSync(content: String): Boolean = problems(sync(content)).isEmpty()

    /** The file with the version in the team config URL set to the plugin version. Everything else stays. */
    fun sync(content: String): String = content.lines().joinToString("\n") { line ->
        if (PARENT_CONFIG.matches(line)) line.replace(urlPattern, url) else line
    }

    private fun parentConfig(content: String): String? =
        content.lines().firstNotNullOfOrNull { PARENT_CONFIG.matchEntire(it)?.groupValues?.get(1) }

    companion object {
        const val PATH = "iosApp/.swiftlint.yml"
        private const val SNAPSHOT = "-SNAPSHOT"
        private val PARENT_CONFIG = Regex("""\s*parent_config:\s*["']?([^"'\s#]+)["']?\s*(#.*)?""")
        private val STRICT = Regex("""^\s*strict:\s*true\s*(#.*)?$""", RegexOption.MULTILINE)
    }
}

/**
 * The Xcode Run Script from the README, which runs SwiftLint. Its first line is [MARKER].
 * Without the script SwiftLint never runs, and the iOS build stays green, so the plugin looks for the marker
 * in the repository's Xcode projects.
 */
internal object SwiftlintRunScript {
    const val MARKER = "# futured-lint: SwiftLint Run Script"

    /**
     * Null when one of the Xcode projects runs the script, otherwise the reason.
     * A repository without a committed Xcode project, such as one that XcodeGen or Tuist generates, passes:
     * there is nothing to check.
     *
     * @param projects the content of each `project.pbxproj`.
     */
    fun problem(projects: List<String>): String? = when {
        projects.isEmpty() || projects.any { MARKER in it } -> null
        else -> "no Xcode project runs the SwiftLint Run Script from the README"
    }

    /** The `project.pbxproj` files in the repository, without build output and dependencies. */
    fun projectFiles(root: File): List<File> = root.walkTopDown()
        .maxDepth(MAX_DEPTH)
        .onEnter { it == root || (!it.name.startsWith(".") && it.name !in SKIPPED_DIRS) }
        .filter { it.name == "project.pbxproj" && it.parentFile.name.endsWith(".xcodeproj") }
        .toList()

    // iosApp/iosApp.xcodeproj/project.pbxproj is depth 3; allow one folder more.
    private const val MAX_DEPTH = 4
    private val SKIPPED_DIRS = setOf("build", "Pods", "Carthage", "DerivedData", "node_modules")
}
