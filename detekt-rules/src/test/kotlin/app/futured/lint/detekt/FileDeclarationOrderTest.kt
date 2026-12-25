package app.futured.lint.detekt

import app.futured.lint.detekt.layout.withTypes
import app.futured.lint.detekt.layout.withoutClasspath
import dev.detekt.api.Finding
import dev.detekt.test.utils.KotlinAnalysisApiEngine
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.kotlin.config.LanguageVersionSettingsImpl
import org.jetbrains.kotlin.psi.KtFile
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class FileDeclarationOrderTest {

    private val compose = "package androidx.compose.runtime\nannotation class Composable"
    private val preview = """
        package androidx.compose.ui.tooling.preview

        @Repeatable
        annotation class Preview(val name: String = "")
        @Preview("light") @Preview("dark")
        annotation class PreviewLightDark
        interface PreviewParameterProvider<T> { val values: Sequence<T> }
    """
    private val errors = """
        package com.example.core.outcome

        annotation class IncludeErrors(vararg val templates: kotlin.reflect.KClass<*>)
    """
    private val useCase = """
        package com.example.core.usecase

        interface UseCase<A, T> { suspend fun execute(args: A): T }
    """
    private val imports = """
        import androidx.compose.runtime.Composable
        import androidx.compose.ui.tooling.preview.Preview
        import androidx.compose.ui.tooling.preview.PreviewLightDark
        import androidx.compose.ui.tooling.preview.PreviewParameterProvider
        import com.example.core.outcome.IncludeErrors
        import com.example.core.usecase.UseCase
    """

    @Nested
    inner class Order {

        @Test
        fun `allows the full order`() {
            val code = """
                @file:Suppress("unused")

                package com.example

                $imports

                private const val LIMIT = 3
                val shared = LIMIT

                interface Catalog { fun find(args: CatalogArgs): CatalogResult }

                internal class DefaultCatalog : Catalog {
                    override fun find(args: CatalogArgs) = CatalogResult(args.id)
                }

                data class CatalogArgs(val id: String)
                data class CatalogResult(val id: String)
                private class Cache

                @IncludeErrors
                internal sealed interface CatalogErrorTemplate

                fun Catalog.first() = find(CatalogArgs("1"))
                fun Catalog.first(id: String) = find(CatalogArgs(id))
                internal fun Catalog.second() = find(CatalogArgs("2"))
                private fun helper() = Cache()

                private class CatalogProvider : PreviewParameterProvider<Int> { override val values = sequenceOf(1) }

                @Preview
                @Composable
                fun CatalogPreview() = Unit
            """
            assertThat(messages(code, "Catalog.kt")).isEmpty()
        }

        @Test
        fun `reports a supporting data class above the class, with the whole message`() {
            val code = """
                data class SearchArgs(val query: String)
                class Search { fun find(args: SearchArgs) = SearchResult(args.query) }
                data class SearchResult(val text: String)
            """
            assertThat(messages(code, "Search.kt")).containsExactly(
                "`SearchArgs`, a supporting type, stands above `Search`, the main declaration, in `Search.kt`. " +
                    "Why: a reader opens a file for its main declaration and reads down to the details, " +
                    "so what stands out of this order hides what the file is for. " +
                    "Fix: move `SearchArgs` below `Search`.",
            )
        }

        @Test
        fun `leads with the contract, then the implementation, then the models`() {
            assertMoves(
                "class DefaultCatalog : Catalog\ninterface Catalog",
                "Catalog.kt",
                "`DefaultCatalog` below `Catalog`",
            )
            assertMoves(
                "interface Catalog\ndata class Item(val id: Int)\nclass DefaultCatalog : Catalog { fun a() = Item(1) }",
                "Catalog.kt",
                "`Item` below `DefaultCatalog`",
            )
        }

        @Test
        fun `keeps an abstract base next to the implementation, and models of a sealed type with the related types`() {
            val base = "interface Catalog\nabstract class BaseCatalog : Catalog\nclass DefaultCatalog : BaseCatalog()"
            assertThat(messages(base, "Catalog.kt")).isEmpty()
            val sealed = """
                sealed interface Result
                data class Page(val x: Int)
                data class Ok(val page: Page) : Result
                data object No : Result
            """
            assertThat(messages(sealed, "Result.kt")).isEmpty()
            assertMoves("data object No : Result\nsealed interface Result", "Result.kt", "`No` below `Result`")
        }

        @Test
        fun `a private helper type never owns the file`() {
            assertMoves("private class Helper\nclass Search", "Search.kt", "`Helper` below `Search`")
            assertMoves("private class Search\ndata class Page(val x: Int)", "Search.kt", "`Search` below `Page`")
        }

        @Test
        fun `puts the type with the name of the file first among peers`() {
            assertMoves("class Circle\nclass Shape\nclass Square", "Shape.kt", "`Circle` below `Shape`")
            assertThat(messages("class Circle\ndata class Point(val x: Int)\nclass Square", "Shapes.kt")).isEmpty()
        }

        @Test
        fun `orders functions and extensions by visibility after the types, and keeps overloads together`() {
            assertMoves(
                """
                    private fun help() = 1
                    fun a() = 1
                    internal fun b() = 1
                    fun c() = 1
                    fun a(x: Int) = x
                    private class Cache
                """,
                "StringExtensions.kt",
                "`b()` and `help()` below `c()` in this order",
                "`b()` below `c()`",
                "`a(Int)` directly below `a()`",
                "`Cache` above `a()`",
            )
            assertThat(messages("private fun help() = 1\nprivate fun other() = 1", "Helpers.kt")).isEmpty()
        }

        @Test
        fun `compares overloads by the resolved receiver`() {
            val code = """
                typealias Text = String
                fun Text.a() = 1
                fun b() = 1
                fun kotlin.String.a(x: Int) = x
                fun Int.a() = 1
            """
            assertMoves(code, "Extensions.kt", "`kotlin.String.a(Int)` directly below `Text.a()`")
        }

        @Test
        fun `never moves or ranks a property or a type alias`() {
            val code = """
                private val first = 1
                typealias Handler = () -> Unit
                class Search
                private val second = first
                const val LIMIT = 1
                private fun help() = 1
                val third = second
                val Search.size get() = 1
            """
            assertThat(messages(code, "Search.kt")).isEmpty()
        }

        @Test
        fun `accepts a file without declarations`() {
            assertThat(untyped("", "Empty.kt") + untyped("package a", "Empty.kt")).isEmpty()
        }

        @Test
        fun `comments, KDoc and annotations change nothing`() {
            val code = """
                /** About `Search`. */
                // A note.
                @Deprecated("old")
                data class SearchArgs(val query: String)
                // region is only a word here "// endregion"
                // endregion
                /** Main. */
                class Search
            """
            val before = messages(code, "Search.kt").filter { "SearchArgs" in it && "stands" in it }
            assertThat(before).singleElement().asString().endsWith("Fix: move `SearchArgs` below `Search`.")
        }
    }

    @Nested
    inner class Main {

        @Test
        fun `a screen composable leads, then its types, content and helpers`() {
            val code = """
                @Composable private fun Content() = Unit
                internal enum class Tab { ONE }
                @Composable fun Search() = Content()
            """
            assertMoves(
                code,
                "Search.kt",
                "`Tab` and `Content()` below `Search()` in this order",
                "`Tab` below `Search()`",
                header = imports,
            )
            val good = """
                @Composable internal fun Search() = Content()
                class SearchState
                @Composable fun rememberSearchState() = SearchState()
                @Composable private fun Content() = Unit
            """
            assertThat(messages(imports + good, "Search.kt")).isEmpty()
        }

        @Test
        fun `a region with an overload of the main composable among other functions has the place of those`() {
            val code = """
                @Composable fun Search() = Unit
                // region Save
                fun save() = 1
                @Composable internal fun Search(query: String) = Unit
                // endregion
                class SearchState
                fun load() = 1
            """
            assertMoves(
                code,
                "Search.kt",
                "the region `Save` without `Search(String)` below `SearchState`",
                "`Search(String)` directly below `Search()`",
                header = imports,
            )
            val overloads = "@Composable fun Search() = Unit\n@Composable internal fun Search(query: String) = Unit\nclass SearchState"
            assertThat(messages("$imports\n$overloads", "Search.kt")).isEmpty()
        }

        @Test
        fun `keeps silent about a type and a composable when nothing says which one is the main one`() {
            val screen = "@Composable fun SearchScreenUi() = Unit\n"
            val state = "class SearchState\n"
            assertThat(messages(imports + screen + state, "SearchScreen.kt")).isEmpty()
            assertThat(messages(imports + state + screen, "SearchScreen.kt")).isEmpty()
            val helper = "private fun help() = 1\n"
            assertMoves(state + helper + screen, "SearchScreen.kt", "`help()` below `SearchScreenUi()`", header = imports)
        }

        @Test
        fun `the only visible declaration is the main one also when it is a composable`() {
            val code = "private enum class Tab { ONE }\n@Composable fun SearchScreenUi() { Tab.ONE }"
            assertMoves(code, "SearchScreen.kt", "`Tab` below `SearchScreenUi()`", header = imports)
            val value = "private class Impl\n@Composable fun rememberImpl(): Any = Impl()"
            assertThat(messages(imports + value, "SearchScreen.kt")).isEmpty()
        }

        @Test
        fun `a use case leads its arguments, results and error template`() {
            val code = """
                class SearchArgs(val query: String)
                @IncludeErrors internal sealed interface SearchErrorTemplate
                data class SearchResult(val text: String)
                class SearchUseCase : UseCase<SearchArgs, SearchResult> {
                    override suspend fun execute(args: SearchArgs) = SearchResult(args.query)
                }
            """
            assertMoves(
                code,
                "SearchUseCase.kt",
                "`SearchErrorTemplate` below `SearchResult`",
                "`SearchUseCase` above `SearchArgs`",
                header = imports,
            )
            assertThat(messages(imports + code, "Other.kt").filter { "main declaration is" in it }).singleElement()
        }

        @Test
        fun `an implementation with the name of the file and an interface named after it have no clear lead`() {
            val code = "class Search : SearchActions\ninterface SearchActions"
            assertThat(messages(code, "Search.kt")).isEmpty()
            assertThat(messages("class UserMapper { fun map() = User(1) }\ndata class User(val id: Int)", "User.kt")).isEmpty()
        }

        @Test
        fun `recognizes relationships behind aliases and generics`() {
            val code = """
                class DefaultCatalog : Alias<Int>
                interface Catalog<T>
                typealias Alias<T> = Catalog<T>
            """
            assertMoves(code, "Catalog.kt", "`DefaultCatalog` below `Catalog`")
        }

        @Test
        fun `expect and actual declarations and an actual typealias can own the file`() {
            val expect = "expect fun platform(): String\nexpect class Search"
            assertThat(moves(untyped(expect, "Search.kt"))).containsExactly("`platform()` below `Search`")
            val actual = "actual fun platform() = 1\ndata class Args(val x: Int)\nactual typealias Search = String"
            assertThat(
                moves(untyped(actual, "Search.ios.kt")),
            ).containsExactly("`Args` and `platform()` below `Search` in this order", "`Args` below `Search`")
        }
    }

    @Nested
    inner class FileNames {

        private val search = """
            class Search { fun find(args: SearchArgs) = SearchResult(args.query) }
            data class SearchArgs(val query: String)
            data class SearchResult(val text: String)

        """

        @Test
        fun `reports a file that has the name of none of its types`() {
            assertThat(messages(search, "Helpers.kt")).containsExactly(
                "`Helpers.kt` has the name of none of its types, and its main declaration is `Search`. " +
                    "Why: the name of a file should lead a reader to its main declaration. " +
                    "Fix: rename the file to `Search.kt`.",
            )
        }

        @Test
        fun `reports a file with the name of a supporting type or of the implementation`() {
            assertThat(messages(search, "SearchResult.kt")).singleElement().asString()
                .startsWith("`SearchResult.kt` is named after `SearchResult`, but its main declaration is `Search`.")
            val catalog = "interface Catalog\nclass DefaultCatalog : Catalog"
            assertThat(messages(catalog, "DefaultCatalog.kt")).singleElement().asString().endsWith("Fix: rename the file to `Catalog.kt`.")
        }

        @Test
        fun `warns about Swift when the file has top-level functions or properties`() {
            listOf("fun Search.go() = 1", "val limit = 1").forEach {
                assertThat(messages(search + it, "Helpers.kt")).singleElement().asString().endsWith(
                    "Fix: rename the file to `Search.kt` by hand, after a check of its Swift callers: " +
                        "the rename also changes the Swift entry point of its public top-level functions and properties.",
                )
            }
        }

        @Test
        fun `keeps the platform suffix`() {
            assertThat(messages(search, "Search.android.kt")).isEmpty()
            assertThat(messages(search, "Helpers.ios.kt")).singleElement().asString().endsWith("rename the file to `Search.ios.kt`.")
        }

        @Test
        fun `allows a descriptive name for peers, unrelated models and mixed composables`() {
            assertThat(messages("class A\nclass B", "Letters.kt")).isEmpty()
            assertThat(messages("class A\ndata class B(val x: Int)", "Letters.kt")).isEmpty()
            assertThat(messages("interface Shape\nclass Circle : Shape\nclass Square : Shape", "Shapes.kt")).isEmpty()
            assertThat(messages("abstract class Event\ndata class Click(val event: Event) : Event()", "Events.kt")).isEmpty()
            assertThat(messages("$imports$search\n@Composable fun Ui() = Unit", "SearchParts.kt")).isEmpty()
        }

        /**
         * From the source of ktlint 1.8.0 `FilenameRule`: with exactly one class or interface that is not private,
         * it checks the name itself, and with more it checks only that the name is in PascalCase.
         */
        @Test
        fun `leaves what ktlint reports to ktlint`() {
            assertThat(messages("class Search", "Helpers.kt")).isEmpty()
            assertThat(messages("interface Search\nprivate class DefaultSearch : Search", "Helpers.kt")).isEmpty()
            assertThat(messages("class Search\nprivate data class Args(val x: Int)\nfun other() = 1", "Helpers.kt")).isEmpty()
            assertThat(messages(search, "helpers.kt")).isEmpty()
            assertThat(messages(search, "search_helpers.kt")).isEmpty()
            assertThat(messages(search, "Helpers.kt")).hasSize(1)
        }
    }

    @Nested
    inner class Previews {

        @Test
        fun `previews and their providers come last, whatever their visibility`() {
            val code = """
                private class Names : PreviewParameterProvider<Int> { override val values = sequenceOf(1) }
                @Preview @Composable fun SearchPreview() = Unit
                @Composable fun Search() = Unit
                @PreviewLightDark @Composable private fun DarkPreview() = Unit
                @Composable private fun Content() = Unit
            """
            assertMoves(
                code,
                "Search.kt",
                "`Search()` and `Content()` above `Names` in this order",
                "`Content()` above `Names`",
                header = imports,
            )
        }

        @Test
        fun `recognizes a preview by its resolved annotation or supertype, not by its name`() {
            val own = """
                package com.example.ui
                import androidx.compose.ui.tooling.preview.Preview as Show
                @Show annotation class Screens
                typealias Shots = Screens
                annotation class Preview
                abstract class Base<T> : androidx.compose.ui.tooling.preview.PreviewParameterProvider<T>
            """
            val header = "import com.example.ui.*\nimport com.example.ui.Shots as Pics\n"
            val real = "@Pics fun one() = 1\nclass Names : Base<Int>() { override val values = sequenceOf(1) }\nfun two() = 1"
            assertThat(moves(findings(header + real, "Things.kt", own))).containsExactly("`two()` above `one()`")
            val fake = "@Preview fun CameraPreview() = 1\nprivate fun two() = 1"
            assertThat(findings(header + fake, "Things.kt", own)).isEmpty()
        }

        @Test
        fun `a provider never owns the file, also with its name`() {
            val code = "class Names : PreviewParameterProvider<Int> { override val values = sequenceOf(1) }\nclass Search"
            assertMoves(code, "Names.kt", "`Names` below `Search`", header = imports)
        }

        @Test
        fun `a region moves no preview ahead of production code, and a group of previews is one finding`() {
            val hidden = """
                // region Search
                fun a() = 1
                @Preview fun APreview() = 1
                private fun help() = 1
                // endregion
                fun b() = 1
            """
            assertMoves(hidden, "Search.kt", "`APreview()` below `b()`", header = imports)
            val group = """
                // region Previews
                @Preview fun APreview() = 1
                @Preview fun BPreview() = 1
                // endregion
                fun b() = 1
            """
            assertMoves(group, "Search.kt", "the region `Previews` below `b()`", header = imports)
        }
    }

    @Nested
    inner class RegionsInFiles {

        @Test
        fun `one move can bring two families of overloads together`() {
            val code = """
                fun find() = 0
                fun load() = 1
                fun find(i: Int) = i
                fun load(s: String) = s
            """

            assertMoves(code, "Text.kt", "`find(Int)` directly below `find()`")
        }

        @Test
        fun `a region leaves a property behind that may not pass another one`() {
            val code = """
                // region Previews
                private val first = 1
                @Preview fun demo() = first
                // endregion
                private val second = 2
                fun show() = second
            """

            assertMoves(code, "Text.kt", "the region `Previews` without `first` below `show()`", header = imports)
            val free = code.replace("private val second = 2", "private val second get() = 2")
            assertMoves(free, "Text.kt", "the region `Previews` below `show()`", header = imports)
        }

        @Test
        fun `says which of two nested regions with one name it means`() {
            val whole = """
                // region Work
                // region Work
                internal fun find() = 1
                // endregion
                // endregion
                fun load() = 1
            """
            assertThat(messages(whole, "Text.kt")).singleElement().asString()
                .startsWith("The outer region `Work`, a group of internal functions, stands above `load()`")
                .endsWith("Fix: move the outer region `Work` below `load()`.")
            val part = """
                // region Work
                // region Work
                internal fun find() = 1
                // endregion
                fun load() = 1
                fun save() = 1
                // endregion
            """
            assertThat(messages(part, "Text.kt")).singleElement().asString().endsWith(
                "Fix: move `find()` out of the outer region `Work`, below the outer region `Work`, " +
                    "and delete the inner region `Work`, which is then empty.",
            )
        }

        private val group = """
            // region Trim
            fun a() = 1
            private fun help() = 1
            fun b() = 1
            // endregion
        """

        @Test
        fun `a named region keeps helpers next to their function, and moves as one`() {
            assertThat(messages(group + "private fun c() = 1", "Text.kt")).isEmpty()
            assertMoves("private fun c() = 1\n$group", "Text.kt", "`c()` below the region `Trim`")
            val low = "internal fun x() = 1\ninternal fun y() = 1\n$group"
            assertMoves(low, "Text.kt", "the region `Trim` above `x()`")
        }

        @Test
        fun `an unnamed group gives no exception`() {
            val code = "fun a() = 1\nprivate fun help() = 1\nfun b() = 1"
            assertMoves(code, "Text.kt", "`help()` below `b()`")
        }

        @Test
        fun `a region does not move a model ahead of its owner`() {
            val code = """
                // region Models
                data class Args(val x: Int)
                data class Page(val x: Int)
                // endregion
                class Search
            """
            assertMoves(code, "Search.kt", "the region `Models` below `Search`")
            val spanning = """
                // region Search
                data class Args(val x: Int)
                class Search
                fun a() = 1
                // endregion
            """
            assertMoves(spanning, "Search.kt", "`Args` below `Search`")
        }

        @Test
        fun `a region inside a class changes nothing at file scope`() {
            val code = """
                private fun help() = 1
                class Search {
                $group
                }
                fun c() = 1
            """
            assertMoves(code, "Search.kt", "`help()` below `c()`")
        }

        @Test
        fun `reports what a region holds that does not belong together`() {
            val helper = """
                // region Trim
                private fun help() = 1
                fun a() = 1
                // endregion
            """
            assertThat(messages(helper, "Text.kt")).singleElement().asString()
                .startsWith("`help()`, a private function, starts the region `Trim` in `Text.kt`.")
                .endsWith("Fix: move `help()` below `a()`.")
            val mixed = """
                // region Trim
                fun a() = 1
                internal fun b() = 1
                // endregion
            """
            assertThat(messages(mixed, "Text.kt")).singleElement().asString()
                .endsWith("Fix: move `b()` out of the region `Trim`, below the region `Trim`.")
        }

        @Test
        fun `reports each malformed marker at file scope once, and none in a class`() {
            val code = """
                // region
                fun a() = 1
                // endregion
                // region Empty
                // endregion
                // region Open
                fun b() = 1
            """
            assertThat(messages(code, "Text.kt").map { it.substringBefore(". Why") }).containsExactly(
                "This region in `Text.kt` has no name",
                "The region `Empty` in `Text.kt` holds no declaration",
                "The region `Open` in `Text.kt` is never closed",
            )
            assertThat(
                messages(
                    """
                class Text {
                // region Open
                fun b() = 1
                }
            """,
                    "Text.kt",
                ),
            ).isEmpty()
        }

        @Test
        fun `says what to delete when a region gets empty`() {
            val code = """
                // region Help
                private fun help() = 1
                val x = 1
                // endregion
                fun a() = 1
            """
            assertMoves(code, "Text.kt", "the region `Help` without `x` below `a()`")
            val inner = """
                // region Work
                fun a() = 1
                // region Args
                class Args
                // endregion
                // endregion
            """
            assertMoves(inner, "Text.kt", "`Args` above `a()`, and delete the region `Args`, which is then empty")
        }

        @Test
        fun `takes the previews out of a region that a function has to pass`() {
            val code = """
                private fun help() = 1
                // region Trim
                fun a() = 1
                fun b() = 1
                @Preview fun APreview() = 1
                // endregion
            """
            assertMoves(
                code,
                "Text.kt",
                "`help()` and `APreview()` below the region `Trim` in this order",
                header = imports,
            )
        }
    }

    @Nested
    inner class PartialTypes {

        @Test
        fun `a missing annotation class silences only its function`() {
            val code = """
                import com.missing.Mystery
                @Mystery fun first() = 1
                private fun help() = 1
                fun load() = 1
            """
            assertThat(moves(partly(code, "Things.kt"))).containsExactly("`help()` below `load()`")
        }

        @Test
        fun `a missing supertype silences only its class`() {
            val code = """
                class Names : com.missing.Base()
                data class Args(val x: Int)
                private fun help() = 1
                class Search
                fun load() = 1
            """
            assertThat(moves(partly(code, "Search.kt"))).containsExactly("`Args` below `Search`", "`help()` below `load()`")
            val unknown = "class Names : com.missing.Base() { fun a() = Args(1) }\ndata class Args(val x: Int)"
            assertThat(partly(unknown, "Helpers.kt")).isEmpty()
        }

        @Test
        fun `a multipreview whose own annotation is missing may be a preview`() {
            val code = """
                import com.missing.Preview
                @Preview annotation class Shots
                private fun help() = 1
                @Shots fun a() = 1
            """
            assertThat(partly(code, "Shots.kt")).isEmpty()
        }

        @Test
        fun `without a classpath an explicit import still tells what an annotation is`() {
            val code = """
                @Preview fun SearchPreview() = Unit
                private class Names : PreviewParameterProvider<Int>
                private enum class Tab { ONE }
                @Composable fun Search() = Unit
            """
            assertThat(moves(untyped(imports + code, "Search.kt"))).containsExactly(
                "`Tab` above `SearchPreview()`",
                "`Search()` and `Tab` above `SearchPreview()` in this order",
            )
        }

        @Test
        fun `survives code that does not compile`() {
            listOf(
                "class", "fun", "fun ()", "class A : A\nclass B : A", "interface A : B\ninterface B : A\nclass C : A",
                "// region X\nclass {\n// endregion", "@ fun a() = 1\nclass B", "object\nfun x(", "typealias A = A\nclass A\nclass B : A",
            ).forEach { code -> partly(code, "A.kt") }
        }
    }

    @Nested
    inner class Identities {

        private val twoProblems = """
            private fun help(x: Int) = 1
            private fun help(x: String) = 1
            fun a() = 1
            fun b() = 1

        """

        @Test
        fun `two problems in a file have two identities, with the package and the file`() {
            assertThat(identities("package one\n$twoProblems", "Text.kt"))
                .containsExactly("one.Text.kt\$position help(Int)", "one.Text.kt\$position help(String)")
            assertThat(identities("package two\n$twoProblems", "Text.kt")).allMatch { it.startsWith("two.") }
            assertThat(
                identities(
                    """
                // region
                fun a() = 1
                // endregion
                // region
                fun a(x: Int) = 1
                // endregion
            """,
                    "A.kt",
                ),
            )
                .doesNotHaveDuplicates().hasSize(2)
        }

        @Test
        fun `an unrelated edit keeps the identities`() {
            val before = identities(twoProblems, "Text.kt")
            val edits = listOf(
                "// A comment.\n" + twoProblems,
                "/** Doc. */ @Suppress " + twoProblems,
                twoProblems.replace(" = 1", " = 2"),
                twoProblems + "val x = 1\nprivate fun other() = 1",
                "class Args\n$twoProblems",
            )
            edits.forEach { assertThat(identities(it, "Text.kt")).describedAs(it).isEqualTo(before) }
            assertThat(
                identities(
                    """
                class B
                fun c() = 1
                class D

            """,
                    "Text.kt",
                ),
            ).containsExactly("Text.kt\$position c()")
        }

        @Test
        fun `the file name and the order are two findings`() {
            val code = "data class Args(val x: Int)\nclass Search { fun find(args: Args) = 1 }"
            assertThat(identities(code, "Helpers.kt")).containsExactly("Helpers.kt\$position Args", "Helpers.kt\$file name Search")
        }

        private fun identities(code: String, name: String) = findings(code, name).map { it.entity.signature }
    }

    @Nested
    inner class OwnersAndFixes {

        @Test
        fun `the fixes of one report fit together in any order`() {
            val code = """
                internal fun b() = 1
                private fun help() = 1
                fun a() = 1
                fun c() = 1
            """
            assertMoves(code, "Text.kt", "`b()` below `c()`", "`b()` and `help()` below `c()` in this order")
        }

        @Test
        fun `names a place outside a region that keeps nothing to stand next to`() {
            val code = """
                // region Work
                // region Save
                interface Main { fun a(): MainArgs? }
                data class MainArgs(val x: Int)
                // endregion
                private fun load(x: Int) = x
                // endregion
                fun load(x: String) = x
                class DefaultMain : Main { override fun a(): MainArgs? = null }
            """
            assertMoves(
                code,
                "Main.kt",
                "the region `Work` without `Main` and `MainArgs` below `load(String)`",
                "`DefaultMain` and `MainArgs` above `load(String)` in this order",
            )
        }

        @Test
        fun `an overload does not go between two others that belong together`() {
            val code = """
                fun find() = 1
                private fun find(x: Int) = x
                fun save() = 1
                fun find(x: String) = x
            """
            assertMoves(code, "Text.kt", "`find(String)` directly below `find(Int)`")
        }

        @Test
        fun `a region that two fixes empty is deleted with the last of them`() {
            val code = """
                fun a() = 1
                fun c() = 1
                // region Both
                private class A
                @Preview fun APreview() = 1
                // endregion
                fun b() = 1
            """
            assertMoves(
                code,
                "Text.kt",
                "`A` above `a()`, and delete the region `Both` when nothing is left in it",
                "`APreview()` below `b()`, and delete the region `Both` when nothing is left in it",
                header = imports,
            )
        }

        @Test
        fun `sends no overload to where it is, and none above the main declaration`() {
            val code = """
                fun load() = 1
                internal fun load(x: Int) = x
                // region UI
                fun load(x: String) = x
                @Composable fun Ui() = Unit
                // endregion
            """
            assertMoves(code, "Ui.kt", "`load()` directly below `load(String)`, and `load(Int)` below the region `UI`", header = imports)
            val fixed = """
                // region UI
                fun load(x: String) = x
                fun load() = 1
                @Composable fun Ui() = Unit
                // endregion
                internal fun load(x: Int) = x
            """
            assertThat(messages(imports + fixed, "Ui.kt")).isEmpty()
        }

        @Test
        fun `without a main declaration a type stands on either side of the composables, but above the functions`() {
            val state = "data class State(val x: Int)\n"
            val format = "fun format(s: State) = s\n"
            val label = "@Composable internal fun Label(s: State) = s\n"
            val publicLabel = "@Composable fun Label(s: State) = s\n"
            listOf(state + format + label, label + state, state + publicLabel + format, publicLabel + state + format).forEach {
                assertThat(messages(imports + it, "Widgets.kt")).describedAs(it).isEmpty()
            }
            assertMoves(format + state, "Widgets.kt", "`format()` below `State`")
            assertMoves(format + state + publicLabel, "Widgets.kt", "`format()` below `State`", header = imports)
            assertMoves(label + state + format, "Widgets.kt", "`Label()` below `format()`", header = imports)
        }

        @Test
        fun `names the real mixture of a region with the main composable`() {
            val code = """
                // region All
                @Composable internal fun Screen() = Unit
                fun load() = 1
                internal fun fetch() = 1
                // endregion
            """
            assertThat(messages(imports + code, "Screen.kt")).singleElement().asString().startsWith(
                "`fetch()`, an internal function, is in the region `All` of `Screen.kt`, " +
                    "which holds public functions and `Screen()`, the main declaration.",
            )
        }

        @Test
        fun `a template that the file is named after still stands below its owner`() {
            val template = "@IncludeErrors internal sealed interface SearchErrorTemplate\n"
            val owner = "class Search { fun find() = 1 }"
            val both = messages(imports + template + owner, "SearchErrorTemplate.kt")
            assertThat(both).hasSize(2)
            assertThat(both[0]).endsWith("Fix: move `SearchErrorTemplate` below `Search`.")
            assertThat(
                both[1],
            ).startsWith("`SearchErrorTemplate.kt` is named after `SearchErrorTemplate`, but its main declaration is `Search`.")
            val model = "data class SearchError(val x: Int)"
            assertThat(messages(imports + template + model, "SearchErrorTemplate.kt")).isEmpty()
        }

        @Test
        fun `a composable extension can be the main declaration`() {
            listOf("String", "ColumnScope").forEach { receiver ->
                val code = "interface ColumnScope\nprivate enum class Tab { ONE }\n@Composable fun $receiver.Screen() = Unit"
                assertThat(messages(imports + code, "Screen.kt")).describedAs(receiver).singleElement().asString()
                    .startsWith("`$receiver.Screen()`, the main declaration, stands below `ColumnScope`")
            }
            assertThat(messages("class A\nfun String.Screen() = 1", "Screen.kt")).isEmpty()
        }

        @Test
        fun `a data class that is the only implementation stands before the other models`() {
            val code = """
                interface Catalog { fun page(): Page }
                data class Page(val x: Int)
                data class StaticCatalog(val page: Page) : Catalog { override fun page() = page }
            """
            assertMoves(code, "Catalog.kt", "`Page` below `StaticCatalog`")
            val peers = code + "\ndata class OtherCatalog(val page: Page) : Catalog { override fun page() = page }"
            assertThat(messages(peers, "Catalog.kt")).isEmpty()
        }

        @Test
        fun `follows the bounds of type parameters and the signatures of nested types`() {
            val result = "\nsealed interface SearchResult"
            listOf(
                "class Search<T : SearchResult>",
                "class Search<T> where T : Any, T : List<SearchResult>",
                "class Search { fun <T : SearchResult> find(): T? = null }",
                "class Search { class Params(val result: SearchResult) }",
                "class Search { interface A { interface B { fun x(): SearchResult } } }",
            ).forEach { search ->
                assertThat(messages(search + result, "Helpers.kt")).describedAs(search).singleElement().asString()
                    .endsWith("Fix: rename the file to `Search.kt`.")
            }
            val nested = "class Search { fun find(): Result.Page? = null }\nsealed interface Result { class Page }"
            assertThat(messages(nested, "Helpers.kt")).hasSize(1)
        }

        @Test
        fun `reports the name of a file with one type and functions that are all about it, where ktlint does not`() {
            val search = "class Search\n"
            listOf(
                "fun open(search: Search) = 1",
                "fun createSearch() = Search()",
                "fun Search.a() = 1\nfun open(x: List<Search>) = 1",
            ).forEach {
                assertThat(messages(search + it, "Helpers.kt")).describedAs(it).singleElement().asString()
                    .contains("its main declaration is `Search`", "Fix: rename the file to `Search.kt` by hand")
            }
            assertThat(messages("object Search\nfun a(): Search = Search", "Helpers.kt")).hasSize(1)
            // ktlint 1.8.0 reports these itself, see FilenameBorderTest in ktlint-rules.
            listOf("fun createSearch(): Search = Search()", "fun Search.a() = 1", "fun all(): List<Search> = emptyList()").forEach {
                assertThat(messages(search + it, "Helpers.kt")).describedAs(it).isEmpty()
            }
            assertThat(messages(search + "fun open(search: Search) = 1\nfun other() = 1", "Helpers.kt")).isEmpty()
            assertThat(messages(search + "fun open(search: Search) = 1\nval limit = 1", "Helpers.kt")).isEmpty()
            assertThat(
                messages("data class User(val x: Int)\nfun toUser(x: Int) = User(x)\nfun name(user: User) = 1", "UserMapping.kt"),
            ).isEmpty()
        }

        @Test
        fun `without a classpath a fully qualified name is as certain as an import`() {
            val code = """
                @androidx.compose.ui.tooling.preview.Preview fun SearchPreview() = Unit
                private class Names : androidx.compose.ui.tooling.preview.PreviewParameterProvider<Int>
                fun a() = 1
                fun b() = 1
                fun c() = 1
            """
            assertThat(moves(untyped(code, "Things.kt"))).containsExactly("`SearchPreview()` below `c()`", "`Names` below `c()`")
        }
    }

    /** What only the previews of a file use belongs to them as much as to the production code. */
    @Nested
    inner class PreviewHelpers {

        @Test
        fun `a helper of a preview stands with the previews`() {
            val code = """
                @Composable internal fun OrderTimeline() = StepCard()
                @Composable private fun StepCard() = Unit
                // region preview
                @Preview @Composable internal fun OrderTimelinePreview() { OrderTimeline(); timelineStep() }
                internal fun timelineStep() = Unit
                // endregion preview
            """
            assertThat(messages(imports + code, "OrderTimeline.kt")).isEmpty()
        }

        @Test
        fun `a helper may stand in its section, before the first preview or between them`() {
            val main = "@Composable fun Card() = row()\n"
            val shared = "internal fun shared() = 1\n"
            val row = "private fun row() = Unit\n"
            val one = "@Preview fun OnePreview() = sample()\n"
            val two = "@Preview fun TwoPreview() = sample()\n"
            listOf("internal fun sample() = 1\n", "private fun sample() = 1\n").forEach { helper ->
                listOf(
                    main + shared + helper + row + one + two,
                    main + shared + row + helper + one + two,
                    main + shared + row + one + helper + two,
                    main + shared + row + one + two + helper,
                ).forEach {
                    assertThat(messages(imports + it, "Card.kt")).describedAs(it).isEmpty()
                }
            }
        }

        @Test
        fun `reports a helper in a third place`() {
            val code = """
                @Composable fun Card() { row(); cell() }
                private fun row() = Unit
                internal fun sample() = 1
                private fun cell() = Unit
                @Preview fun CardPreview() = sample()
            """
            assertThat(messages(imports + code, "Card.kt")).singleElement().asString()
                .startsWith("`sample()`, a preview helper, stands above `cell()`, a private function, in `Card.kt`.")
                .endsWith("Fix: move `sample()` below `cell()`.")
        }

        @Test
        fun `classes, objects and helpers of helpers count`() {
            val code = """
                @Composable fun Card(state: State) = row()
                class State
                private fun row() = Unit
                internal object CardPreviewData { private val items = listOf(item()) }
                private fun item() = Item(limit)
                private val limit = 3
                private data class Item(val x: Int)
                @Preview fun CardPreview() = Card(State()).also { CardPreviewData.toString() }
                private class Names : PreviewParameterProvider<Label> { override val values = sequenceOf(Label()) }
                internal class Label
            """
            assertThat(messages(imports + code, "Card.kt")).isEmpty()
        }

        @Test
        fun `a helper makes nothing else wrong`() {
            val overloads = """
                fun load() = row()
                internal fun sample() = 1
                private fun load(x: Int) = x
                internal fun save() = load(1)
                private fun row() = 1
                @Preview fun APreview() = sample()
            """
            assertMoves(overloads, "Text.kt", "`sample()` below `row()`", header = imports)
            val owner = """
                // region Previews
                @Preview fun CardPreview() = Card(CardPreviewData.x)
                internal object CardPreviewData { val x = 1 }
                // endregion
                class Card(val x: Int)
            """
            assertMoves(owner, "Things.kt", "the region `Previews` below `Card`", header = imports)
        }

        @Test
        fun `what production code uses, or what is public, is no helper`() {
            val code = """
                @Preview fun APreview() { shared(); open() }
                internal fun shared() = 1
                fun open() = 1
                fun a() = shared()
            """
            val moves = arrayOf("`shared()` and `APreview()` below `a()` in this order", "`shared()` below `a()`")
            assertMoves(code, "Text.kt", *moves, header = imports)
            val recursive = """
                private fun a(): Int = b()
                private fun b(): Int = a()
                internal fun c() = 1
                @Preview fun APreview() = 1
            """
            assertThat(messages(imports + recursive, "Text.kt")).hasSize(1)
        }

        @Test
        fun `a private function goes below the production code, not below the previews`() {
            val code = """
                @Composable fun CouponScreenUi() { Row() }
                @Composable private fun Row() = Unit
                @Composable internal fun CouponSheet() = CouponScreenUi()
                // region Previews
                @Preview @Composable internal fun EmptyPreview() = Showcase()
                @Preview @Composable internal fun FullPreview() = Showcase()
                @Composable internal fun Showcase() = Unit
                // endregion Previews
            """
            assertMoves(code, "CouponScreenUi.kt", "`Row()` below `CouponSheet()`", header = imports)
            val two = code.replace("private fun Row() = Unit", "private fun Row() = Cell()\n@Composable private fun Cell() = Unit")
                .replace("// region Previews", "@Composable internal fun CouponCard() = CouponSheet()\n// region Previews")
            assertMoves(two, "CouponScreenUi.kt", "`Row()` below `CouponCard()`", "`Cell()` below `CouponCard()`", header = imports)
        }

        @Test
        fun `a region of previews and their helpers moves as one`() {
            val code = """
                // region Previews
                @Preview fun CardPreview() = sample(limit)
                private const val limit = 1
                private fun sample(x: Int) = x
                // endregion
                @Composable fun Card() = Unit
            """
            assertMoves(code, "Card.kt", "the region `Previews` below `Card()`", header = imports)
        }

        @Test
        fun `is silent when a reference that does not resolve may make it a helper`() {
            fun code(call: String) = """
                import androidx.compose.runtime.Composable
                import androidx.compose.ui.tooling.preview.Preview
                @Composable fun Card() { row(); cell() }
                private fun row() = Unit
                internal fun RowScope.sample() = 1
                private fun cell() = Unit
                @Preview fun CardPreview() { $call }
            """
            assertThat(moves(untyped(code("Row { sample() }"), "Card.kt"))).isEmpty()
            assertThat(moves(untyped(code("Row { }"), "Card.kt"))).containsExactly("`row()` below `RowScope.sample()`")
        }
    }

    @Nested
    inner class PreviewRegions {

        @Test
        fun `reports the production function in a region of previews once, and leaves the previews there`() {
            val code = """
                @Composable fun Card() = row()
                // region Previews
                @Preview fun OnePreview() = Card()
                internal fun shared() = 1
                @Preview fun TwoPreview() = Card()
                // endregion
                private fun row() = Unit
            """
            val alone = code.replace("private fun row() = Unit", "").replace("= row()", "= Unit")
            assertThat(messages(imports + alone, "Card.kt")).singleElement().asString()
                .startsWith("`shared()`, an internal function, is in the region `Previews` of `Card.kt`, which holds previews.")
                .endsWith("Fix: move `shared()` out of the region `Previews`, below `Card()`.")
            assertMoves(
                code,
                "Card.kt",
                "the region `Previews` without `shared()` below `row()`",
                "`shared()` out of the region `Previews`, below `Card()`",
                header = imports,
            )
        }

        @Test
        fun `does not call a region of mostly previews a group of functions`() {
            val code = """
                // region Previews
                internal fun shared() = 1
                @Preview fun OnePreview() = 1
                @Preview fun TwoPreview() = 1
                // endregion
                private class State
                internal fun load(): Any = State()
            """
            assertThat(messages(imports + code, "Text.kt")).noneMatch { "a group of internal functions" in it }
        }

        @Test
        fun `a type goes into no region that loses all that is in it`() {
            val code = """
                // region Main
                // region Work
                enum class Result { ONE }
                // endregion
                // region Other
                @Preview fun one() = 1
                private fun detail() = 1
                // endregion
                @Preview fun two() = 1
                fun load() = 1
                // endregion
                class Search { fun b(): Int = 1 }
            """
            val functions = "`load()`, `detail()`, `one()` and `two()` below the region `Main` in this order, " +
                "and delete the region `Other`, which is then empty"
            assertMoves(code, "Small.kt", functions, functions, "`Search` below the region `Work`", header = imports)
        }

        @Test
        fun `as many previews as functions are a region of previews when one starts it, private functions aside`() {
            val code = """
                // region Work
                private fun find() = 1
                @Preview fun one() = 1
                internal fun help() = 1
                @Preview fun two() = 1
                // endregion
            """
            assertThat(messages(imports + code, "Text.kt")).hasSize(2).allMatch { "which holds previews" in it }
        }

        @Test
        fun `a region takes along the functions that would send it back`() {
            val code = """
                // region Save
                internal fun a() = 1
                internal fun b() = 1
                internal fun c() = 1
                fun save() = 1
                // endregion
                class Helper
            """
            assertThat(moves(findings(code, "Text.kt"))).contains(
                "the region `Save` (without `a()`, `b()` and `c()`), `a()`, `b()` and `c()` below `Helper` in this order",
            )
        }

        @Test
        fun `a region stays when only an overload that joins another one stands below it`() {
            val code = """
                fun load() = 1
                fun save() = 1
                // region Work
                internal fun find() = 1
                // endregion
                // region Main
                fun load(x: Int) = x
                // endregion
            """
            assertMoves(
                code,
                "Text.kt",
                "`load(Int)` directly below `load()`, and delete the region `Main`, which is then empty",
            )
        }

        @Test
        fun `the main declaration and its previews stay in one region`() {
            val code = """
                // region Card
                @Composable fun Card() = Unit
                @Preview fun OnePreview() = Card()
                @Preview fun TwoPreview() = Card()
                // endregion
            """
            assertThat(messages(imports + code, "Card.kt")).isEmpty()
        }
    }

    @Nested
    inner class NamesOfFunctionsAndTypes {

        private val types = """
            private class A
            private class B
            private enum class C { ONE }

        """.trimIndent()

        @Test
        fun `a function with the name of the file in lower case comes first when it is all that is visible`() {
            val function = "fun String.autoStatusBar() = this\n"
            assertThat(messages(function + "fun autoStatusBar(x: Int) = x\n" + types, "AutoStatusBar.kt")).isEmpty()
            assertThat(messages(function + types + "private fun help() = 1", "AutoStatusBar.kt")).isEmpty()
            assertMoves(types + function, "AutoStatusBar.kt", "`String.autoStatusBar()` above `A`")
            assertMoves(function + types, "StatusBar.kt", "`String.autoStatusBar()` below `C`")
            assertMoves(function + types + "class D", "AutoStatusBar.kt", "`String.autoStatusBar()` below `C`", "`D` above `A`")
        }

        @Test
        fun `an internal type does not compete with a public one that has the name of the file`() {
            val code = """
                data class FaqItemsDto(val items: List<FaqItemDto>)
                data class FaqItemDto(val x: Int)
                internal object FaqItemsSerializer { fun read(): FaqItemsDto? = null; fun one(): FaqItemDto? = null }
            """
            assertMoves(code, "FaqItemDto.kt", "`FaqItemsDto` below `FaqItemDto`")
            val internalOwner = "data class SearchResult(val x: Int)\ninternal class Search { fun find(): SearchResult? = null }"
            assertThat(messages(internalOwner, "SearchResult.kt")).isEmpty()
            val equal = "class UserMapper { fun map(): User? = null }\ndata class User(val x: Int)"
            assertThat(messages(equal, "User.kt")).isEmpty()
            val internal = equal.replace("data", "internal data").replace("class UserMapper", "internal class UserMapper")
            assertThat(messages(internal, "User.kt")).isEmpty()
        }

        @Test
        fun `a visible composable silences the check of the name`() {
            val code = """
                class SuggestionLiftState
                @Composable fun Lift(state: SuggestionLiftState) = Unit
                @Composable fun Drop(state: SuggestionLiftState) = Unit
            """
            assertThat(messages(imports + code, "SuggestionLift.kt")).isEmpty()
        }

        @Test
        fun `speaks of Swift only when the file exports something, and of the platform files with expect`() {
            val search = "class Search { fun find(): SearchResult? = null }\ndata class SearchResult(val x: Int)\n"
            fun fix(more: String) = untyped(search + more, "Helpers.kt").single().message.substringAfter("Fix: ")
            assertThat(fix("internal fun a() = 1\ninternal val b = 1\nprivate fun c() = 1")).isEqualTo("rename the file to `Search.kt`.")
            assertThat(fix("fun a() = 1")).contains("Swift entry point")
            assertThat(fix("val a = 1")).contains("Swift entry point")
            assertThat(fix("internal expect fun a(): Int")).isEqualTo(
                "rename the file to `Search.kt`, and give its platform files, such as `Helpers.android.kt` and `Helpers.ios.kt`, " +
                    "the same new name.",
            )
            assertThat(fix("expect fun a(): Int")).contains("Swift entry point", "its platform files")
        }
    }

    private fun assertMoves(code: String, name: String, vararg expected: String, header: String = "") {
        val moves = moves(findings("${header.trimIndent()}\n${code.trimIndent()}", name))
        assertThat(moves).containsExactly(*expected)
    }

    private fun moves(findings: List<Finding>): List<String> =
        findings.map { it.message.substringAfter("Fix: ").removePrefix("move ").removeSuffix(".").substringBefore(", or put it") }

    private fun messages(code: String, name: String) = findings(code, name).map { it.message }

    private fun findings(code: String, name: String, vararg more: String): List<Finding> =
        withTypes(code.trimLines(), compose, preview, errors, useCase, *more) { it.check(name) }

    /** With the standard library, but types that are missing. */
    private fun partly(code: String, name: String): List<Finding> = KotlinAnalysisApiEngine().use {
        it.compile(code.trimLines(), listOf(compose, preview).map(String::trimIndent), allowCompilationErrors = true).check(name)
    }

    private fun untyped(code: String, name: String): List<Finding> = withoutClasspath(code.trimLines()) { it.check(name) }

    private fun String.trimLines() = lines().joinToString("\n") { it.trim() }

    private fun KtFile.check(name: String): List<Finding> {
        virtualFile.rename(null, name)
        return FileDeclarationOrder().visitFile(this, LanguageVersionSettingsImpl.DEFAULT)
    }
}
