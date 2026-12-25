package app.futured.lint.detekt.layout

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class DeclarationLabelTest {

    @Test
    fun `overloads have different labels`() {
        val labels = mapOf(
            "fun add(name: String) = 1" to "add(String)",
            "fun add(vararg names: String) = 1" to "add(vararg String)",
            "fun <T> add(item: T) = 1" to "<T> add(T)",
            "fun <T : Number> add(item: T) = 1" to "<T : Number> add(T)",
            "fun <reified T : CharSequence> add(item: T) = 1" to "<T : CharSequence> add(T)",
            "fun <T : Number, R> add(item: T, other: R) where T : Comparable<T>, R : Any = 1" to
                "<T : Number & Comparable<T>, R : Any> add(T, R)",
            "fun <T : Number> T.add() = 1" to "<T : Number> T.add()",
            "fun <T : CharSequence> T.add() = 1" to "<T : CharSequence> T.add()",
        )

        assertThat(parse(labels.keys.joinToString("\n")).declarations.map { it.label }).containsExactlyElementsOf(labels.values)
    }
}
