package app.futured.lint.detekt.layout

import app.futured.lint.detekt.layout.FunctionBand.INTERNAL_OR_PROTECTED
import app.futured.lint.detekt.layout.FunctionBand.PRIVATE
import app.futured.lint.detekt.layout.FunctionBand.PUBLIC
import org.assertj.core.api.Assertions.assertThat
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

    private fun order(code: String, bandOf: (KtNamedFunction) -> FunctionBand? = { FunctionBand.of(it) }): FunctionOrder {
        val file = parse(code)
        return FunctionOrder(file.declarations.filterIsInstance<KtNamedFunction>(), parseRegions(file), bandOf)
    }
}
