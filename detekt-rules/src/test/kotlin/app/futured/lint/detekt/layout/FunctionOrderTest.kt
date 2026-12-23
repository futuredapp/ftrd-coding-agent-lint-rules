package app.futured.lint.detekt.layout

import app.futured.lint.detekt.layout.FunctionBand.INTERNAL_OR_PROTECTED
import app.futured.lint.detekt.layout.FunctionBand.PRIVATE
import app.futured.lint.detekt.layout.FunctionBand.PUBLIC
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.junit.jupiter.api.Test
import kotlin.random.Random

class FunctionOrderTest {

    @Test
    fun `reads the band from the modifiers`() {
        val file =
            parse(
                """
            fun a() = 1
            public fun b() = 1
            internal fun c() = 1
            protected fun d() = 1
            private fun e() = 1
        """,
            )

        assertThat(file.declarations.map { FunctionBand.of(it) })
            .containsExactly(PUBLIC, PUBLIC, INTERNAL_OR_PROTECTED, INTERNAL_OR_PROTECTED, PRIVATE)
    }

    @Test
    fun `works at file scope and counts a named region as one block`() {
        val order = order(
            """
            fun a() = 1
            // region Search
            fun b() = c()
            private fun c() = 1
            fun d() = e()
            private fun e() = 1
            // endregion
            internal fun f() = 1
            private fun g() = 1
            """,
        )

        assertThat(order.blocks.map { block -> block.functions.map { it.name } })
            .containsExactly(listOf("a"), listOf("b", "c", "d", "e"), listOf("f"), listOf("g"))
        assertThat(order.blocks.map { it.band }).containsExactly(PUBLIC, PUBLIC, INTERNAL_OR_PROTECTED, PRIVATE)
        assertThat(order.regionProblems).isEmpty()
    }

    @Test
    fun `a private-only region is a private block`() {
        val order =
            order(
                """
            // region Helpers
            private fun a() = 1
            private fun b() = 1
            // endregion
        """,
            )

        assertThat(order.blocks.single().band).isEqualTo(PRIVATE)
        assertThat(order.regionProblems).isEmpty()
    }

    @Test
    fun `reports a region that starts with a helper or mixes two bands`() {
        val order = order(
            """
            // region Late
            private fun a() = 1
            fun b() = 1
            // endregion
            // region Mixed
            fun c() = 1
            internal fun d() = 1
            protected fun e() = 1
            // endregion
            """,
        )

        assertThat(order.regionProblems.map { Triple(it.kind, it.function.name, it.anchor.name) }).containsExactly(
            Triple(RegionContentProblem.Kind.STARTS_WITH_HELPER, "a", "b"),
            Triple(RegionContentProblem.Kind.OTHER_BAND, "d", "c"),
            Triple(RegionContentProblem.Kind.OTHER_BAND, "e", "c"),
        )
    }

    @Test
    fun `leaves out functions without a band, and a region that holds only them and helpers`() {
        val order = order(
            """
            fun skipped1() = 1
            // region Unknown
            fun skipped2() = 1
            private fun a() = 1
            // endregion
            private fun b() = 1
            """,
        ) { if (it.name.orEmpty().startsWith("skipped")) null else FunctionBand.of(it) }

        assertThat(order.blocks.map { it.first.name }).containsExactly("b")
    }

    @Test
    fun `a less visible overload next to its more visible one is not judged on its own`() {
        val order = order("fun load() = load(1)\nprivate fun load(page: Int) = page\nfun other() = 1")

        assertThat(order.blocks.map { it.first.name }).containsExactly("load", "other")
    }

    @Test
    fun `a function without a band hides no overload next to it`() {
        val unknown = { function: KtNamedFunction -> FunctionBand.of(function).takeIf { function.valueParameters.isNotEmpty() } }
        val before = order("fun load() = 1\nprivate fun load(id: Int) = id", unknown)
        val after = order("private fun load(id: Int) = id\nfun load() = 1", unknown)
        val between = order("fun load(id: Int) = 1\nfun load() = 1\nprivate fun load(name: String) = 1", unknown)

        assertThat(before.blocks.map { it.band }).containsExactly(PRIVATE)
        assertThat(after.blocks.map { it.band }).containsExactly(PRIVATE)
        assertThat(between.blocks.map { it.band }).containsExactly(PUBLIC, PRIVATE)
        assertThat((before.blocks + after.blocks + between.blocks).flatMap { it.functions }).allMatch { it.valueParameters.isNotEmpty() }
    }

    @Test
    fun `a less visible overload is next to its more visible one only without a declaration or a region between them`() {
        val separators = listOf(
            "val x = 1",
            "typealias X = Int",
            "class X",
            "// region X\nval x = 1\n// endregion",
            "// region X\n// endregion",
        )

        separators.forEach { separator ->
            val order = order("private fun load(page: Int) = page\n$separator\nfun load() = load(1)")
            assertThat(order.blocks.map { it.band }).describedAs(separator).containsExactly(PRIVATE, PUBLIC)
        }
        val commented =
            order(
                """
            private fun load(page: Int) = page
            // One page.
            /** All pages. */
            fun load() = load(1)
        """,
            )
        assertThat(commented.blocks).hasSize(1)
    }

    @Test
    fun `finds overloads that a region boundary and another function separate`() {
        val find = "fun find() = 1\nfun refresh() = 1"
        assertThat(
            separatedIn(
                """
            // region A
            $find
            // endregion
            fun find(x: Int) = x
        """,
            ),
        ).containsExactly("find(Int)")
        assertThat(
            separatedIn(
                """
            // region A
            $find
            // endregion
            // region B
            fun find(x: Int) = x
            // endregion
        """,
            ),
        )
            .containsExactly("find(Int)")
        assertThat(
            separatedIn(
                """
            fun find() = 1
            // region A
            fun refresh() = 1
            fun find(x: Int) = x
            // endregion
        """,
            ),
        )
            .containsExactly("find(Int)")
    }

    @Test
    fun `a region boundary alone separates no overloads, and neither does another visibility`() {
        assertThat(
            separatedIn(
                """
            // region A
            fun find() = help()
            private fun help() = 1
            // endregion
            fun find(x: Int) = x
        """,
            ),
        ).isEmpty()
        assertThat(
            separatedIn(
                """
            // region A
            fun find() = 1
            fun other() = 1
            // endregion
            internal fun find(x: Int) = x
        """,
            ),
        ).isEmpty()
    }

    @Test
    fun `private overloads in a public region may each stay next to their operation`() {
        val region = """
            // region Search
            fun findByName() = help("")
            private fun help(x: String) = x
            fun findByCode() = help(1)
            private fun help(x: Int) = x
            // endregion
            private fun help(x: Long) = x
        """

        assertThat(separatedIn(region)).isEmpty()
    }

    @Test
    fun `receivers of the same type make overloads, however they are spelled`() {
        val spellings = listOf(
            "String.find()" to "kotlin.String.find(x: Int)",
            "String.find()" to "Text.find(x: Int)",
            "Map<String, Int?>.find()" to "Map< Text, Int? >.find(x: Int)",
            "<T> List<T>.find()" to "<R> List<R>.find(x: Int)",
            "<T : Comparable<T>> T.find()" to "<R : Comparable<R>> R.find(x: Int)",
            "<T : Any> Map<T, T>.find()" to "<K, V : Any> Map<V, V>.find(x: Int)",
            "(suspend (Int) -> String).find()" to "(suspend (Int) -> Text).find(x: Int)",
        )

        spellings.forEach { (one, two) -> assertThat(typedSeparatedIn(one, two)).describedAs("$one, $two").hasSize(1) }
    }

    @Test
    fun `the order of generic bounds makes no difference, what they bind does`() {
        val same = listOf(
            "<T> T.find()" to "<U> U.find(x: Int)" to ("where T : Number, T : Comparable<T>" to "where U : Comparable<U>, U : Number"),
            "<T, S> T.find()" to "<S, T> T.find(x: Int)" to
                ("where T : List<S>, T : Comparable<S>" to "where T : Comparable<S>, T : List<S>"),
            "<T> T.find()" to "<T : Any?> T.find(x: Int)" to ("" to ""),
        )
        same.forEach { (functions, bounds) -> assertThat(typedSeparatedIn(functions, bounds)).describedAs("$bounds").hasSize(1) }

        val different = "<T, S> T.find()" to "<T, S, U> T.find(x: Int)" to
            ("where T : List<S>, T : Comparable<S>" to "where T : List<S>, T : Comparable<U>")
        assertThat(typedSeparatedIn(different.first, different.second)).isEmpty()
    }

    @Test
    fun `receivers of different types make no overloads`() {
        val different = listOf(
            "String.find()" to "String?.find(x: Int)",
            "List<Int>.find()" to "List<String>.find(x: Int)",
            "<T> Map<T, T>.find()" to "<K, V> Map<K, V>.find(x: Int)",
            "<T : Number> T.find()" to "<T : CharSequence> T.find(x: Int)",
            "((Int) -> String).find()" to "(suspend (Int) -> String).find(x: Int)",
            "Array<Int>.find()" to "Array<out Int>.find(x: Int)",
            "find()" to "String.find(x: Int)",
        )

        different.forEach { (one, two) -> assertThat(typedSeparatedIn(one, two)).describedAs("$one, $two").isEmpty() }
    }

    @Test
    fun `an unresolved receiver matches only when nothing in it can differ`() {
        val same = listOf(
            "Page<Int>.find()" to "Page</* item */ Int>.find(x: Int)",
            "<T : Foo> T.find()" to "<R : Foo> R.find(x: Int)",
            "<T : Foo> Page<T>.find()" to "<R : /* x */ Foo> Page< R >.find(x: Int)",
        )
        val different = listOf(
            "<T : Foo> T.find()" to "<T : Bar> T.find(x: Int)",
            "<T : Foo> Page<T>.find()" to "<T> Page<T>.find(x: Int)",
            "<T, R> Page.T.find()" to "<T, R> Page.R.find(x: Int)",
        )
        fun separated(one: String, two: String) = withoutClasspath(
            """
            import lib.*
            fun $one = 1
            fun other() = 1
            fun $two = x
        """,
        ) { file ->
            order(file).let { it.separatedOverloads(it.blocks).size }
        }

        same.forEach { (one, two) -> assertThat(separated(one, two)).describedAs("$one, $two").isEqualTo(1) }
        different.forEach { (one, two) -> assertThat(separated(one, two)).describedAs("$one, $two").isZero() }
    }

    @Test
    fun `an unresolved receiver is compared by its text`() {
        val code = """
            import lib.Page
            fun Page<Int>.find() = 1
            fun other() = 1
            fun %s.find(x: Int) = x
        """

        val (same, other) = listOf("Page< Int >", "Page<String>").map { receiver ->
            withoutClasspath(code.format(receiver)) { file -> order(file).let { it.separatedOverloads(it.blocks).size } }
        }
        assertThat(same).isEqualTo(1)
        assertThat(other).isZero()
    }

    @Test
    fun `finds overloads that another function of the same band separates`() {
        val order =
            order(
                """
            fun a() = 1
            fun b() = 1
            fun a(x: Int) = x
            fun a(x: String) = x
            fun String.a() = 1
            fun Int.a() = 1
        """,
            )

        val separated = order.separatedOverloads(order.blocks).single()
        assertThat(separated.function.valueParameters.single().text).isEqualTo("x: Int")
        assertThat(separated.overload.valueParameters).isEmpty()
    }

    @Test
    fun `overloads with another band go beside a region, and only above one that starts with a function`() {
        fun placeAfter(start: String): OverloadPlace {
            val region = listOf("// region Load", start, "fun load() = 1", "fun sync() = 1", "// endregion")
            val rest = listOf("fun save() = 1", "fun load(x: Int) = x", "internal fun load(x: String) = x")
            val order = order((region + rest).joinToString("\n"))
            return order.separatedOverloads(order.blocks).single().place
        }

        val beside = placeAfter("")
        assertThat(beside.region?.name).isEqualTo("Load")
        assertThat(beside.goesBelow).isFalse()
        assertThat(beside.leaving).isEmpty()
        val inside = placeAfter("val x = 1")
        assertThat(inside.region).isNull()
        assertThat(inside.goesBelow).isTrue()
        assertThat(inside.leaving.map { it.label }).containsExactly("load(String)")
    }

    @Test
    fun `an ignored declaration does not separate a less visible overload from its more visible one`() {
        val file = parse("fun load() = 1\ninternal fun sample() = 1\nprivate fun load(x: Int) = x")
        val (load, sample, other) = file.declarations.filterIsInstance<KtNamedFunction>()
        fun blocks(ignored: Set<KtNamedFunction>) =
            FunctionOrder(listOf(load, other), parseRegions(file), leadingRegion = null, ignored) { FunctionBand.of(it) }.blocks

        assertThat(blocks(emptySet())).hasSize(2)
        assertThat(blocks(setOf(sample)).single().functions).containsExactly(load, other)
    }

    @Test
    fun `without a region its functions stand outside, but do not join an overload across its border`() {
        val file = parse(
            """
                // region A
                private fun load(x: Int) = x
                // endregion
                fun load() = 1
            """.trimIndent(),
        )
        val functions = file.declarations.filterIsInstance<KtNamedFunction>()
        val regions = parseRegions(file)
        val blocks = FunctionOrder(functions, regions.without(regions.roots.toSet())) { FunctionBand.of(it) }.blocks

        assertThat(blocks.map { it.region }).containsExactly(null, null)
        assertThat(blocks.map { it.functions }).isEqualTo(functions.map { listOf(it) })
    }

    @Test
    fun `sends no overload above the region that has to stay first`() {
        val file = parse(
            """
            // region Main
            fun load(x: String) = x
            fun main() = 1
            // endregion
            fun load() = 1
            internal fun load(x: Int) = x
            """.trimIndent(),
        )
        val functions = file.declarations.filterIsInstance<KtNamedFunction>()
        val regions = parseRegions(file)
        val free = FunctionOrder(functions, regions) { FunctionBand.of(it) }
        val leading = FunctionOrder(functions, regions, leadingRegion = regions.roots.single()) { FunctionBand.of(it) }

        val above = free.separatedOverloads(free.blocks).single().place
        assertThat(above.region).isNotNull()
        assertThat(above.goesBelow).isFalse()

        val inside = leading.separatedOverloads(leading.blocks).single().place
        assertThat(inside.region).isNull()
        assertThat(inside.goesBelow).isTrue()
        assertThat(inside.leaving.map { it.label }).containsExactly("load(Int)")
    }

    @Test
    fun `helpers in a region and other bands do not separate overloads`() {
        val order = order(
            """
            fun a() = 1
            private fun a(x: String) = x
            // region Search
            fun find(x: Int) = help(x)
            private fun help(x: Int) = x
            fun find(x: String) = x
            // endregion
            internal fun b() = 1
            private fun c() = 1
            """,
        )

        assertThat(order.separatedOverloads(order.blocks)).isEmpty()
    }

    @Test
    fun `finds overloads separated inside a region`() {
        val order =
            order(
                """
            // region Search
            fun find(x: Int) = x
            fun other() = 1
            fun find(x: String) = x
            // endregion
        """,
            )

        assertThat(order.separatedOverloads(order.blocks).single().function.valueParameters.single().text).isEqualTo("x: String")
    }

    @Test
    fun `moves as few items as possible, and the one that belongs lower when the number is equal`() {
        assertThat(moved(6, 3)).containsExactly(0)
        assertThat(moved(6, 6, 3)).containsExactly(2)
        assertThat(moved(8, 1, 2, 3)).containsExactly(0)
        assertThat(moved(1, 3, 6, 3, 6, 7)).containsExactly(2)
        assertThat(moved(1, 2, 2, 3)).isEmpty()
    }

    @Test
    fun `adding an item in its right place changes no earlier result`() {
        val random = Random(46)
        repeat(3_000) {
            val ranks = List(random.nextInt(1, 9)) { index -> index to random.nextInt(5) }
            val kept = inOrder(ranks) { it.second }
            val movedBefore = ranks - kept.toSet()
            val position = random.nextInt(ranks.size + 1)
            val added = -1 to random.nextInt(5)
            val edited = ranks.take(position) + added + ranks.drop(position)
            val fits = edited.filter { it == added || it in kept }.zipWithNext().all { (a, b) -> a.second <= b.second }

            if (fits) assertThat(edited - inOrder(edited) { it.second }.toSet()).isEqualTo(movedBefore)
        }
    }

    private fun moved(vararg ranks: Int): List<Int> =
        ranks.indices - inOrder(ranks.indices.toList()) { ranks[it] }.toSet()

    private fun separatedIn(code: String): List<String> = order(code).let { it.separatedOverloads(it.blocks) }.map { it.function.label }

    private fun typedSeparatedIn(functions: Pair<String, String>, bounds: Pair<String, String>): List<String> {
        val code = "fun ${functions.first}: Int ${bounds.first} = 1\nfun other() = 1\nfun ${functions.second}: Int ${bounds.second} = x"
        return withTypes(code) { file -> order(file).let { it.separatedOverloads(it.blocks) }.map { it.toString() } }
    }

    private fun typedSeparatedIn(one: String, two: String): List<String> =
        withTypes(
            """
            typealias Text = String
            fun $one = 1
            fun other() = 1
            fun $two = x
        """,
        ) { file ->
            order(file).let { it.separatedOverloads(it.blocks) }.map { it.function.label }
        }

    private fun order(code: String, bandOf: (KtNamedFunction) -> FunctionBand? = { FunctionBand.of(it) }): FunctionOrder =
        order(parse(code), bandOf)

    private fun order(file: KtFile, bandOf: (KtNamedFunction) -> FunctionBand? = { FunctionBand.of(it) }): FunctionOrder =
        FunctionOrder(file.declarations.filterIsInstance<KtNamedFunction>(), parseRegions(file), bandOf)
}
