package app.futured.lint.gradle

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class TeamFilesTest {

    @Test
    fun `sync puts the team block first and keeps the project sections below it`() {
        val synced = EditorconfigBlock.sync(lines("root = true", "", SWIFT_SECTION), TEAM)

        assertThat(synced).isEqualTo(
            lines(
                EditorconfigBlock.BEGIN,
                TEAM.trimEnd(),
                EditorconfigBlock.END,
                "",
                "# Project settings. Sections below override the Futured block above.",
                "",
                SWIFT_SECTION,
            ),
        )
        assertThat(EditorconfigBlock.problem(synced, TEAM)).isNull()
    }

    @Test
    fun `sync replaces an old block in place and keeps everything around it`() {
        val oldBegin = "# >>> futured-lint: managed by ftrd-coding-agent-lint-rules, do not edit inside >>>"
        val old = lines(oldBegin, "root = true", "max_line_length = 120", EditorconfigBlock.END, "", SWIFT_SECTION)

        val synced = EditorconfigBlock.sync(old, TEAM)

        assertThat(synced).isEqualTo(lines(EditorconfigBlock.BEGIN, TEAM.trimEnd(), EditorconfigBlock.END, "", SWIFT_SECTION))
        assertThat(EditorconfigBlock.sync(synced, TEAM)).isEqualTo(synced)
    }

    @Test
    fun `a changed or missing team block is a problem`() {
        val synced = EditorconfigBlock.sync(null, TEAM)

        assertThat(EditorconfigBlock.problem(null, TEAM)).isEqualTo(".editorconfig is missing")
        assertThat(EditorconfigBlock.problem(lines("root = true"), TEAM)).isEqualTo(".editorconfig has no Futured block")
        assertThat(EditorconfigBlock.problem(synced.replace("140", "200"), TEAM))
            .isEqualTo("the Futured block in .editorconfig differs from this plugin version")
        assertThat(EditorconfigBlock.problem(synced + lines("", "[*.kt]", "max_line_length = 200"), TEAM)).isNull()
    }

    @Test
    fun `the SwiftLint config at the plugin version passes`() {
        val config = SwiftlintConfig("app.futured.lint", "0.3.0")

        assertThat(config.url)
            .isEqualTo("https://repo1.maven.org/maven2/app/futured/lint/swiftlint-config/0.3.0/swiftlint-config-0.3.0.yml")
        assertThat(config.problems(swiftlint(config.url))).isEmpty()
    }

    @Test
    fun `an older version in the URL is a problem that sync fixes`() {
        val config = SwiftlintConfig("app.futured.lint", "0.3.0")
        val old = swiftlint(SwiftlintConfig("app.futured.lint", "0.2.0").url)

        assertThat(config.problems(old)).containsExactly("iosApp/.swiftlint.yml uses swiftlint-config 0.2.0, but the plugin is 0.3.0")
        assertThat(config.canSync(old)).isTrue()
        assertThat(config.sync(old)).isEqualTo(swiftlint(config.url))
    }

    @Test
    fun `a project config without the team parent or strict mode needs a migration`() {
        val config = SwiftlintConfig("app.futured.lint", "0.3.0")
        val own = lines("disabled_rules:", "  - line_length")
        val local = lines("parent_config: .swiftlint-futured.yml", STRICT)
        val notStrict = lines("parent_config: ${config.url}")

        assertThat(config.problems(own))
            .containsExactly("iosApp/.swiftlint.yml has no parent_config", "iosApp/.swiftlint.yml does not set strict: true")
        assertThat(config.problems(local)).containsExactly("parent_config in iosApp/.swiftlint.yml is not the Futured SwiftLint config")
        assertThat(config.problems(notStrict)).containsExactly("iosApp/.swiftlint.yml does not set strict: true")
        assertThat(config.canSync(own)).isFalse()
        assertThat(config.canSync(local)).isFalse()
    }

    @Test
    fun `a snapshot plugin accepts any parent config, because its config is not on Maven Central`() {
        val config = SwiftlintConfig("app.futured.lint", "0.3.0-SNAPSHOT")

        assertThat(config.problems(lines("parent_config: ../../swiftlint-config/swiftlint.yml", STRICT))).isEmpty()
        assertThat(config.problems(lines(STRICT))).containsExactly("iosApp/.swiftlint.yml has no parent_config")
    }

    @Test
    fun `an Xcode project without the Run Script is a problem, and no Xcode project is none`() {
        val withScript = """shellScript = "${SwiftlintRunScript.MARKER}\nif test -d \"/opt/homebrew/bin/\"; then";"""
        val withOldScript = """shellScript = "if which swiftlint >/dev/null; then\n  swiftlint\nfi";"""

        assertThat(SwiftlintRunScript.problem(listOf(withOldScript, withScript))).isNull()
        assertThat(SwiftlintRunScript.problem(emptyList())).isNull()
        assertThat(SwiftlintRunScript.problem(listOf(withOldScript)))
            .isEqualTo("no Xcode project runs the SwiftLint Run Script from the README")
    }

    @Test
    fun `the Xcode projects are found below the root, but not in build output or dependencies`(@TempDir root: File) {
        listOf("iosApp/iosApp.xcodeproj", "iosApp/build/Copy.xcodeproj", "iosApp/Pods/Pods.xcodeproj", ".git/Old.xcodeproj")
            .forEach { root.resolve("$it/project.pbxproj").apply { parentFile.mkdirs() }.writeText("") }

        assertThat(SwiftlintRunScript.projectFiles(root).map { it.relativeTo(root).invariantSeparatorsPath })
            .containsExactly("iosApp/iosApp.xcodeproj/project.pbxproj")
    }

    private fun swiftlint(url: String) = lines("parent_config: $url", "# reason", STRICT, "", "disabled_rules:", "  - todo")

    private companion object {
        const val STRICT = "strict: true"
        const val SWIFT_SECTION = "[*.swift]"
        val TEAM = lines("root = true", "[*.{kt,kts}]", "max_line_length = 140")

        /** The lines joined into file content with a final newline. */
        fun lines(vararg lines: String) = lines.joinToString(separator = "\n", postfix = "\n")
    }
}
