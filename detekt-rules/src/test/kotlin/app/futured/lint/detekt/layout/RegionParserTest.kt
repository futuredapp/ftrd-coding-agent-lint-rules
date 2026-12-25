package app.futured.lint.detekt.layout

import app.futured.lint.detekt.layout.RegionProblem.Kind
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class RegionParserTest {

    @Test
    fun `reads every marker spelling in a class body`() {
        val regions = inClass(
            """
            // region Spaced name
            fun a() = Unit
            // endregion
            //region Compact
            fun b() = Unit
            //endregion
            //   region   Repeated
            fun c() = Unit
            // endregion Repeated
            """,
        )

        assertThat(regions.roots.map { it.name }).containsExactly("Spaced name", "Compact", "Repeated")
        assertThat(regions.problems).isEmpty()
    }

    @Test
    fun `knows which declarations a region holds, also next to KDoc, annotations and other comments`() {
        val body = """
            fun before() = Unit
            // region Search

            // A note.
            /** Doc. */
            @Deprecated("")
            fun first() = Unit

            val second = 1
            // endregion
            /** Doc. */
            fun after() = Unit
        """
        val klass = parse("class A {\n$body\n}").classNamed("A")
        val regions = parseRegions(checkNotNull(klass.body))

        val inside = klass.declarations.filter { regions.pathTo(it).isNotEmpty() }.map { (it as KtNamedDeclaration).name }
        assertThat(inside).containsExactly("first", "second")
        assertThat(regions.problems).isEmpty()
    }

    @Test
    fun `nests regions and gives the path from the outermost one`() {
        val klass = parse(
            """
            class A {
                // region Screen.Actions
                fun a() = Unit
                // region Search
                fun b() = Unit
                // endregion Search
                // region Detail
                fun c() = Unit
                // endregion
                // endregion Screen.Actions
            }
            """,
        ).classNamed("A")
        val regions = parseRegions(checkNotNull(klass.body))

        assertThat(regions.problems).isEmpty()
        assertThat(regions.roots.single().nested.map { it.name }).containsExactly("Search", "Detail")
        assertThat(regions.pathTo(klass.function("a")).map { it.name }).containsExactly("Screen.Actions")
        assertThat(regions.pathTo(klass.function("c")).map { it.name }).containsExactly("Screen.Actions", "Detail")
    }

    @Test
    fun `reads a file and its classes as separate scopes`() {
        val file = parse(
            """
            // region Imports
            import kotlin.math.abs
            // endregion

            // region Models
            class A {
                // region Search
                fun a() = Unit
                // endregion
            }

            class B
            // endregion

            fun top() {
                // region Body
                println()
            }
            """,
        )

        val regions = parseRegions(file)
        assertThat(regions.roots.map { it.name }).containsExactly("Imports", "Models")
        assertThat(regions.problems).isEmpty()
        val models = file.declarations.filterIsInstance<KtClassOrObject>()
        assertThat(models.map { regions.pathTo(it).single().name }).containsExactly("Models", "Models")
        assertThat(parseRegions(checkNotNull(file.classNamed("A").body)).roots.map { it.name }).containsExactly("Search")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            """
                /**
                 * // region Doc
                 */
                fun a() = Unit
            """,
            "/* region Block */\nfun a() = Unit",
            """
                /*
                // region Block
                */
                fun a() = Unit
            """,
            """
                fun a() {
                    // region Body
                    println()
                }
            """,
            "fun a() = Unit // region Trailing",
            "// regions are nice\nfun a() = Unit",
            "// the region Name\nfun a() = Unit",
            "// Region Name\nfun a() = Unit",
        ],
    )
    fun `ignores text that is no standalone marker of this scope`(body: String) {
        val regions = parseRegions(checkNotNull(parse("class A {\n$body\n}").classNamed("A").body))

        assertThat(regions.roots).isEmpty()
        assertThat(regions.problems).isEmpty()
    }

    @Test
    fun `a marker inside a declaration is none, so its partner is reported`() {
        val annotated =
            inClass(
                """
            @Suppress("X")
            // region Search
            fun a() = 1
            // endregion
        """,
            )
        assertThat(annotated.roots).isEmpty()
        assertThat(annotated.problems.map { it.kind }).containsExactly(Kind.ORPHANED)

        val accessor =
            inClass(
                """
            // region State
            val a: Int
            // endregion
            get() = 1
            fun b() = 1
        """,
            )
        assertThat(accessor.roots).isEmpty()
        assertThat(accessor.problems.map { it.kind }).containsExactly(Kind.UNCLOSED)

        assertThat(
            inClass(
                """
            val a: Int
            // region Getter
            get() = 1
            fun b() = 1
        """,
            ).problems,
        ).isEmpty()
    }

    @Test
    fun `ignores marker text in a string`() {
        val quotes = "\"".repeat(3)
        val regions = inClass("val a = $quotes\n// region Text\n$quotes")

        assertThat(regions.roots).isEmpty()
        assertThat(regions.problems).isEmpty()
    }

    @Test
    fun `reports each kind of malformed marker once`() {
        assertThat(problems("// region\nfun a() = Unit\n// endregion")).containsExactly(Kind.UNNAMED to "// region")
        assertThat(problems("// region A\n\n// endregion")).containsExactly(Kind.EMPTY to "// region A")
        assertThat(problems("// region A\n// Only a comment.\n// endregion A")).containsExactly(Kind.EMPTY to "// region A")
        assertThat(problems("// region A\nfun a() = Unit")).containsExactly(Kind.UNCLOSED to "// region A")
        assertThat(problems("fun a() = Unit\n// endregion")).containsExactly(Kind.ORPHANED to "// endregion")
        assertThat(problems("// region A\nfun a() = Unit\n// endregion B")).containsExactly(Kind.MISMATCHED to "// endregion B")
    }

    @Test
    fun `one mistake gives one problem, also when a marker is wrong in two ways`() {
        assertThat(problems("// region\n// endregion B")).containsExactly(Kind.UNNAMED to "// region")
        assertThat(problems("// region A\n// endregion B")).containsExactly(Kind.MISMATCHED to "// endregion B")
        assertThat(
            problems(
                """
            // region A
            // region B
            // endregion
            // endregion
        """,
            ),
        ).containsExactly(Kind.EMPTY to "// region B")
        assertThat(problems("// region\nfun a() = Unit")).containsExactly(Kind.UNCLOSED to "// region")
    }

    @Test
    fun `a closing name of an outer region leaves only the inner one unclosed`() {
        val regions =
            inClass(
                """
            // region A
            fun a() = Unit
            // region B
            fun b() = Unit
            // endregion A
            fun c() = Unit
        """,
            )

        assertThat(regions.problems.map { it.kind to it.marker.text }).containsExactly(Kind.UNCLOSED to "// region B")
        assertThat(regions.roots.map { it.name }).containsExactly("A")
    }

    @Test
    fun `keeps a good region inside an unclosed one`() {
        val regions =
            inClass(
                """
            // region A
            fun a() = Unit
            // region B
            fun b() = Unit
            // endregion B
        """,
            )

        assertThat(regions.problems.map { it.marker.text }).containsExactly("// region A")
        assertThat(regions.roots.map { it.name }).containsExactly("B")
    }

    @Test
    fun `says where a missing marker leaves the extent of a region open`() {
        val unclosed = parse(
            """
            class A {
            fun a() = Unit
            // region R
            fun b() = Unit
            }
        """,
        ).classNamed("A")
        val orphaned = parse(
            """
            class A {
            fun a() = Unit
            // endregion
            fun b() = Unit
            }
        """,
        ).classNamed("A")

        val openRegions = parseRegions(checkNotNull(unclosed.body))
        assertThat(listOf("a", "b").map { openRegions.isExtentUnknownAt(unclosed.function(it)) }).containsExactly(false, true)
        val closedRegions = parseRegions(checkNotNull(orphaned.body))
        assertThat(listOf("a", "b").map { closedRegions.isExtentUnknownAt(orphaned.function(it)) }).containsExactly(true, false)
    }

    @Test
    fun `calls each region by words that fit no other one`() {
        fun region(vararg content: String) = listOf("// region Work", *content, "// endregion").joinToString("\n")
        fun shown(body: String): List<String> {
            val regions = inClass(body)
            return generateSequence(regions.roots) { level -> level.flatMap { it.nested }.ifEmpty { null } }.flatten()
                .map { regions.shown(it, start = "`a()`") }.toList()
        }
        val a = "fun a() = Unit"

        assertThat(shown(region(a))).containsExactly("the region `Work`")
        assertThat(shown("${region(a)}\n${region(a)}")).containsOnly("the region `Work` that starts with `a()`")
        assertThat(shown(region(region(a)))).containsExactly("the outer region `Work`", "the inner region `Work`")
        assertThat(shown(region(region(region(region(a)))))).containsExactly(
            "the outer region `Work`",
            "the 2nd outermost region `Work`",
            "the 3rd outermost region `Work`",
            "the inner region `Work`",
        )
        // Only the inner ones share their words.
        assertThat(shown(region(region(a), region(a)))).containsExactly(
            "the outer region `Work`",
            "the inner region `Work` that starts with `a()`",
            "the inner region `Work` that starts with `a()`",
        )
        // A plain name would fit all three.
        assertThat(shown("${region(region(a))}\n${region(a)}")).containsExactly(
            "the outer region `Work`",
            "the region `Work` that starts with `a()`",
            "the inner region `Work`",
        )
    }

    @Test
    fun `the message says what, why and how to fix`() {
        Kind.entries.forEach { kind ->
            val marker = inClass("// region A\nfun a() = Unit").problems.single().marker
            val message = RegionProblem(kind, marker, "A").messageIn("`Search`")
            assertThat(message).contains("`Search`").contains(" Why: ").contains(" Fix: ")
        }
    }

    @Test
    fun `equal markers have different identities, which an edit elsewhere does not change`() {
        val body = """
            // region
            fun a() = Unit
            // endregion
            // region
            fun b(x: Int) = Unit
            // endregion
        """
        val identities = inClass(body).problems.map { it.identity }

        assertThat(identities).doesNotHaveDuplicates().hasSize(2)
        assertThat(
            inClass(
                """
            val x = 1

            $body
            fun c() = Unit
        """,
            ).problems.map { it.identity },
        ).isEqualTo(identities)
    }

    private fun inClass(body: String) = parseRegions(checkNotNull(parse("class A {\n${body.trimIndent()}\n}").classNamed("A").body))

    private fun problems(body: String) = inClass(body).problems.map { it.kind to it.marker.text }
}
