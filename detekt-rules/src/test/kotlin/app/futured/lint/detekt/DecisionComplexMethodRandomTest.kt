package app.futured.lint.detekt

import dev.detekt.test.utils.compileContentForTest
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.psiUtil.getChildOfType
import org.junit.jupiter.api.Test
import kotlin.random.Random

/**
 * Nests the constructs at random and knows the points of each block from the way it was built, without the syntax tree.
 * The seed is fixed, so a failure is the same on every run.
 */
class DecisionComplexMethodRandomTest {

    private val random = Random(seed = 14)

    @Test
    fun `random nested code has the points it was built with`() {
        repeat(RUNS) { assertPoints(block(DEPTH)) }
    }

    @Test
    fun `moving a block changes nothing, an if adds 1 and one more flat arm in a table is free`() {
        repeat(RUNS) {
            val block = block(DEPTH)
            val arms = listOf("0 -> println()", "1 -> { ${block.code} }")

            assertThat(points("val g = { ${block.code} }")).isEqualTo(points(block.code))
            assertThat(points("fun g() { ${block.code} }")).isEqualTo(points(block.code))
            assertThat(points("if (a) { ${block.code} }")).isEqualTo(points(block.code) + 1)
            assertThat(points(table(arms + "2 -> println()"))).isEqualTo(points(table(arms)))
        }
    }

    private class Block(
        val code: String,
        val points: Int,
    )

    private fun assertPoints(block: Block) {
        assertThat(points(block.code)).describedAs(block.code).isEqualTo(block.points)
    }

    private fun points(body: String): Int {
        val function = compileContentForTest("fun f(a: Boolean, n: Int, s: String?) {\n$body\n}").getChildOfType<KtNamedFunction>()
        return CyclomaticComplexity.calculate(checkNotNull(function)).points.values.sum()
    }

    private fun table(arms: List<String>) = arms.joinToString("\n", prefix = "when (n) {\n", postfix = "\n}")

    private fun block(depth: Int): Block {
        val parts = List(random.nextInt(1, 4)) { if (depth == 0) leaf() else nested(depth - 1) }
        return Block(parts.joinToString("\n") { it.code }, parts.sumOf { it.points })
    }

    private fun leaf() = listOf(
        Block("println(n)", 0),
        Block("s?.trim()?.length", 0),
        Block("s?.let(::println)", 0),
        Block("val b = a && n > 1 || n < 5", 2),
        Block("val c = s ?: \"x\"", 1),
        Block("val c = s ?: return", 0),
        Block("val c = s ?: (throw IllegalStateException(s ?: \"x\"))", 1),
        Block("val c = s ?: error(\"none\")", 0),
        Block("listOf(1).map { it + 1 }", 0),
    ).random(random)

    private fun nested(depth: Int): Block {
        val block = block(depth)
        val other = block(depth)
        val both = block.points + other.points
        return listOf(
            { Block("if (a) { ${block.code} } else { ${other.code} }", both + 1) },
            { Block("for (i in 1..n) { ${block.code}\nif (a) break else continue }", block.points + 2) },
            { Block("do { ${block.code} } while (a && n > 1)", block.points + 2) },
            { Block("listOf(1).forEachIndexed { i, x -> ${block.code} }", block.points + 1) },
            { Block("s?.${listOf("let", "run", "also", "apply", "use").random(random)} { ${block.code} }", block.points + 1) },
            { Block("s.${listOf("let", "run", "also", "apply", "use").random(random)} { ${block.code} }", block.points) },
            { Block("try { ${block.code} } catch (e: Exception) { ${other.code} } finally { println() }", both + 1) },
            { Block("s ?: run { ${block.code}\nreturn }", block.points) },
            { Block("s ?: run { ${block.code}\nreturn@run 1 }", block.points + 1) },
            { Block("fun local() { ${block.code} }", block.points) },
            { Block("val g = fun(x: Int) { ${block.code} }", block.points) },
            { Block("object : Runnable { override fun run() { ${block.code} }\ninit { ${other.code} } }", other.points) },
            { whenBlock(subject = "(n)", block, other, table = true) },
            { whenBlock(subject = "(val m = n)", block, other, table = true) },
            { whenBlock(subject = "(true)", block, other, table = false) },
            { whenBlock(subject = "", block, other, table = false) },
        ).random(random)()
    }

    /** Two arms and an `else` with [other] in it. The first arm holds [block], the second one is flat or has a guard. */
    private fun whenBlock(subject: String, block: Block, other: Block, table: Boolean): Block {
        val guarded = table && random.nextBoolean()
        val arms = listOf("1 -> { ${block.code} }", if (guarded) "2 if a -> println()" else "2 -> println()", "else -> { ${other.code} }")
        val armPoints = when {
            !table -> 2
            guarded -> 3
            block.points == 0 -> 1
            else -> 2
        }
        return Block(arms.joinToString("\n", prefix = "when $subject {\n", postfix = "\n}"), block.points + other.points + armPoints)
    }

    private companion object {
        const val RUNS = 50
        const val DEPTH = 4
    }
}
