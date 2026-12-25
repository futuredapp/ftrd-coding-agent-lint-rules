package app.futured.lint.detekt

import app.futured.lint.detekt.layout.withTypes
import dev.detekt.test.TestConfig
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.kotlin.config.LanguageVersionSettingsImpl
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

/** Each switch silences its own category and nothing else. */
class FileDeclarationOrderSwitchesTest {

    private val compose = "package androidx.compose.runtime\nannotation class Composable"
    private val preview = """
        package androidx.compose.ui.tooling.preview
        annotation class Preview
        interface PreviewParameterProvider<T> { val values: Sequence<T> }
    """.trimIndent()

    /** One violation of each switch, and one that is always on: the type below the functions. */
    private val everything = """
        class Search { fun find(args: SearchArgs) = SearchResult(1) }
        data class SearchArgs(val x: Int)
        private fun help() = 1
        fun load(x: Int) = x
        @Preview fun SearchPreview() = 1
        fun other() = 1
        fun load(x: String) = x
        data class SearchResult(val x: Int)
    """
    private val name = "`Helpers.kt` has the name of none of its types"
    private val type = "`SearchResult`, a supporting type, stands below"
    private val order = "`help()`, a private function, stands above"
    private val overload = "`load(String)` is separated from its overload `load(Int)`"
    private val previews = "`SearchPreview()`, a preview, stands above"

    @Test
    fun `each switch silences its category only`() {
        assertMessages(everything, name, order, previews, overload, type)
        assertMessages(everything, order, previews, overload, type, off = arrayOf(NAME))
        assertMessages(everything, name, previews, overload, type, off = arrayOf(FUNCTIONS))
        assertMessages(everything, name, order, previews, type, off = arrayOf(OVERLOADS))
        assertMessages(everything, name, order, overload, type, off = arrayOf(PREVIEWS))
    }

    @Test
    fun `with all switches off the types, the markers and the content of regions are left`() {
        assertMessages(everything, type, off = ALL)
        val regions = """
            // region Work
            private fun help() = 1
            fun load() = help()
            internal fun save() = 1
            @Preview fun LoadPreview() = 1
            // endregion
            // region
            fun other() = 1
            // endregion
        """
        assertMessages(
            regions,
            "`help()`, a private function, starts the region `Work`",
            "`save()`, an internal function, is in the region `Work`",
            "This region in `Helpers.kt` has no name",
            off = ALL,
        )
    }

    @Nested
    inner class FileName {

        @Test
        fun `the name still tells the main declaration`() {
            val code = "data class UserArgs(val x: Int)\nclass Other\nclass User"
            assertFixes(code, "move `User` above `UserArgs`", name = "User.kt", off = arrayOf(NAME))
        }

        @Test
        fun `the main declaration that another name hides still comes first`() {
            val code = "data class SearchArgs(val x: Int)\nclass Search { fun find(args: SearchArgs) = 1 }"
            assertFixes(code, "move `SearchArgs` below `Search`", off = arrayOf(NAME))
        }
    }

    @Nested
    inner class Functions {

        @Test
        fun `any order of visibility is right, but below the main declaration and the types`() {
            val functions = """
                private fun help() = 1
                internal fun save() = 1
                fun load() = 1
                private fun last() = 1
            """
            assertFixes("class Search\n$functions", name = "Search.kt", off = arrayOf(FUNCTIONS))
            assertFixes(
                """
                    private fun help() = 1
                    class Search
                    private class Cache
                    internal fun save() = 1
                    fun load() = 1
                """,
                "move `help()` below `Cache`",
                name = "Search.kt",
                off = arrayOf(FUNCTIONS),
            )
        }

        @Test
        fun `the main composable still leads, and gives no advice about a region`() {
            val code = """
                private fun help() = 1
                @Composable fun Search() = help()
                private fun a() = 1
                fun b() = 1
            """
            val message = messages(code, "Search.kt", FUNCTIONS).single()
            assertThat(message).endsWith("Fix: move `help()` below `Search()`.")
        }

        @Test
        fun `types stand on either side of any free composable, and above the others`() {
            val free = """
                @Composable internal fun A() = 1
                class State
                fun load() = 1
                class Other
            """
            assertFixes(free, "move `load()` below `Other`", off = arrayOf(FUNCTIONS))
            assertFixes("fun load() = 1\n@Composable internal fun A() = 1", off = arrayOf(FUNCTIONS))
        }

        @Test
        fun `a function of another visibility leaves its region, and the message knows no order`() {
            val code = """
                private fun first() = 1
                // region Work
                fun load() = help()
                private fun help() = 1
                internal fun save() = 1
                // endregion
                fun last() = 1
            """
            assertThat(messages(code, "Helpers.kt", FUNCTIONS)).containsExactly(
                "`save()`, an internal function, is in the region `Work` of `Helpers.kt`, which holds public functions. " +
                    "Why: a region groups functions of one visibility with their private helpers. " +
                    "Fix: move `save()` out of the region `Work`, below `last()`.",
            )
        }

        @Test
        fun `an unnamed region is reported without a word about helpers, which need no region then`() {
            val code = "// region\nfun load() = 1\n// endregion"
            assertThat(messages(code, "Helpers.kt").single()).contains("may keep helpers next to their operation")
            assertThat(messages(code, "Helpers.kt", FUNCTIONS).single()).contains("has no name").doesNotContain("helpers")
        }

        @Test
        fun `a function of any visibility between two overloads separates them`() {
            assertFixes(
                "fun load(x: Int) = help()\nprivate fun help() = 1\nfun load(x: String) = x",
                "move `load(String)` directly below `load(Int)`",
                off = arrayOf(FUNCTIONS),
            )
            val region = """
                // region Load
                fun load(x: Int) = help()
                private fun help() = 1
                fun load(x: String) = x
                // endregion
            """
            assertFixes(region, off = arrayOf(FUNCTIONS))
            val mixed = "fun load(x: Int) = 1\nfun other() = 1\nprivate fun load(x: String) = x"
            assertFixes(mixed, off = arrayOf(FUNCTIONS))
        }
    }

    @Nested
    inner class Overloads {

        @Test
        fun `a less visible overload may still stand next to its more visible one`() {
            val code = """
                fun load(x: Int) = 1
                internal fun load(x: String) = x
                fun other() = 1
                fun load(x: Long) = x
            """
            assertFixes(code, off = arrayOf(OVERLOADS))
        }

        @Test
        fun `a function that moves goes to its section, not to its overload`() {
            val code = """
                class A
                fun load(x: Int) = 1
                fun other() = 1
                private fun help() = 1
                private fun last() = 1
                fun load(x: Long) = x
            """
            assertFixes(code, "move `load(Long)` directly below `load(Int)`", name = "A.kt")
            assertFixes(code, "move `load(Long)` above `help()`", name = "A.kt", off = arrayOf(OVERLOADS))
        }
    }

    @Nested
    inner class Previews {

        @Test
        fun `previews, providers and helpers stand anywhere and separate nothing`() {
            val code = """
                @Preview internal fun APreview() = sample()
                interface Search
                class Names : PreviewParameterProvider<Int> { override val values = sequenceOf(1) }
                internal fun sample() = Samples
                class DefaultSearch : Search
                fun load(x: Int) = 1
                @Preview fun BPreview() = 1
                internal fun load(x: String) = x
                internal object Samples
                fun other() = 1
                // region Work
                fun save() = 1
                @Preview fun SavePreview() = 1
                private fun help() = 1
                // endregion
            """
            assertFixes(code, name = "Search.kt", off = arrayOf(PREVIEWS))
        }

        @Test
        fun `a preview never is the main declaration`() {
            val code = "class A\n@Preview @Composable fun Search() = 1\nclass B"
            assertFixes(code, name = "Search.kt", off = arrayOf(PREVIEWS))
        }

        @Test
        fun `a production function may stand in a region of previews`() {
            val code = """
                // region Previews
                @Preview fun APreview() = 1
                @Preview fun BPreview() = 1
                fun load() = 1
                // endregion
                fun other() = 1
            """
            assertThat(messages(code, "Helpers.kt")).anyMatch { "which holds previews" in it }
            assertFixes(code, off = arrayOf(PREVIEWS))
        }

        @Test
        fun `a region that moves takes its previews along`() {
            val functions = """
                // region Work
                fun load() = 1
                @Preview fun LoadPreview() = 1
                // endregion
                class Search
            """
            assertFixes(functions, "move the region `Work` below `Search`", name = "Search.kt", off = arrayOf(PREVIEWS))
            val types = """
                // region Models
                class A
                class Names : PreviewParameterProvider<Int> { override val values = sequenceOf(1) }
                // endregion
                class Search
            """
            assertFixes(types, "move the region `Models` below `Search`", name = "Search.kt", off = arrayOf(PREVIEWS))
        }
    }

    /** The findings in the order of the file. Each one has to have the start of its fix here. */
    private fun assertFixes(code: String, vararg expected: String, name: String = "Helpers.kt", off: Array<String> = emptyArray()) {
        val messages = messages(code, name, *off)
        val fixes = messages.map { it.substringAfter("Fix: ") }
        assertThat(fixes).describedAs("$fixes").hasSameSizeAs(expected)
        assertThat(fixes).allMatch { fix -> expected.any { fix.startsWith(it) } }
        assertThat(expected).allMatch { start -> fixes.any { it.startsWith(start) } }
    }

    /** The start of each message, in the order of the file. */
    private fun assertMessages(code: String, vararg expected: String, off: Array<String> = emptyArray()) {
        val messages = messages(code, "Helpers.kt", *off)
        assertThat(messages).hasSameSizeAs(expected)
        assertThat(messages.zip(expected)).allMatch { (message, start) -> message.startsWith(start) }
    }

    private fun messages(code: String, name: String, vararg off: String): List<String> =
        withTypes(IMPORTS + code.trimIndent(), compose, preview) { file ->
            file.virtualFile.rename(null, name)
            FileDeclarationOrder(TestConfig(*off.map { it to false }.toTypedArray())).visitFile(file, LanguageVersionSettingsImpl.DEFAULT)
        }.map { it.message }

    private companion object {
        const val NAME = "checkFileName"
        const val FUNCTIONS = "checkFunctionOrder"
        const val OVERLOADS = "checkOverloads"
        const val PREVIEWS = "checkPreviews"
        val ALL = arrayOf(NAME, FUNCTIONS, OVERLOADS, PREVIEWS)
        val IMPORTS = """
            import androidx.compose.runtime.Composable
            import androidx.compose.ui.tooling.preview.Preview
            import androidx.compose.ui.tooling.preview.PreviewParameterProvider

        """.trimIndent()
    }
}
