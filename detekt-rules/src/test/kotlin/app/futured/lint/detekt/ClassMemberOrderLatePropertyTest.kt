package app.futured.lint.detekt

import app.futured.lint.detekt.layout.withoutClasspath
import dev.detekt.api.Finding
import dev.detekt.test.TestConfig
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.kotlin.config.LanguageVersionSettingsImpl
import org.junit.jupiter.api.Test

/** A property or `init` block below a function is one finding, at that property. All of this works without types. */
class ClassMemberOrderLatePropertyTest {

    @Test
    fun `reports the late property once, at the property, however many functions stand above it`() {
        val found = findings(
            """
            class Feed {
                private val items = mutableListOf<String>()
                fun load() = Unit
                fun refresh() = Unit
                val title = "Feed"
            }
            """,
        ).single()

        assertThat(found.message).isEqualTo(
            "`title`, a property, stands below `refresh()`, a public function, in `Feed`. " +
                "Why: properties and `init` blocks run from top to bottom, so a reader must see them together. " +
                "Fix: move `title` up to the other properties, which keeps the order of the initialization.",
        )
        assertThat(found.entity.signature).isEqualTo("Feed\$position title")
        assertThat(found.entity.location.source.line).isEqualTo(5)
    }

    @Test
    fun `sends the property to the top of the class when no other one stands there`() {
        assertThat(fixes("fun load() = 1\nval a = 1")).containsExactly(
            "move `a` to the top of the class, which keeps the order of the initialization.",
        )
        assertThat(fixes("fun load() = 1\nval a get() = 1")).containsExactly("move `a` to the top of the class.")
    }

    @Test
    fun `sends the property below the entries of an enum class`() {
        val code = """
            enum class A {
            ONE, TWO;
            fun load() = 1
            val a = 1
            }
        """

        assertThat(messages(code)).singleElement().asString()
            .endsWith("Fix: move `a` up, directly below the enum entries, which keeps the order of the initialization.")
    }

    @Test
    fun `reports a late init block, and each one has an identity of its own`() {
        val code = """
            class A {
                init { println(1) }
                fun load() = 1
                init { println(2) }
                fun save() = 1
                init { println(3) }
            }
        """

        assertThat(messages(code)).containsExactly(
            "The `init` block stands below `load()`, a public function, in `A`. $SPLIT " +
                "Fix: move the `init` block up to the other properties, which keeps the order of the initialization.",
            "The final `init` block stands below `save()`, a public function, in `A`. $SPLIT " +
                "Fix: move the 2 properties and `init` blocks from the `init` block to this `init` block, in their order, " +
                "up to the other properties, which keeps the order of the initialization.",
        )
        val identities = listOf("A\$position init #2", "A\$position init #3")
        assertThat(identities(code)).isEqualTo(identities)
        // Fixing the first one leaves the entry of the other one in a baseline alone.
        val firstFixed = code.replaceFirst("init { println(1) }", "init { println(1) }\ninit { println(2) }")
            .replace("fun load() = 1\n                init { println(2) }", "fun load() = 1")
        assertThat(identities(firstFixed)).isEqualTo(identities.drop(1))
    }

    @Test
    fun `reports an init block at its keyword, not at the comment above it`() {
        val code = """
            class A {
            fun load() = 1
            // Runs last.
            init { }
            }
        """
        val found = findings(code).single()

        assertThat(found.entity.location.source.line).isEqualTo(4)
    }

    @Test
    fun `never sends a late property past the one it needs, applied alone or with the others`() {
        val body = """
            val first = 1
            fun load() = second
            val second = 2
            fun save() = third
            val third = second + 1
        """

        assertThat(fixes(body)).containsExactly(
            "move `second` up to the other properties, which keeps the order of the initialization.",
            "move the 2 properties and `init` blocks from `second` to `third`, in their order, up to the other properties, " +
                "which keeps the order of the initialization.",
        )
        val code = """
            val first = 1
            val second = 2
            val third = second + 1
            fun load() = second
            fun save() = third
        """
        assertThat(fixes(code)).isEmpty()
    }

    @Test
    fun `reports each of several late properties at its own line`() {
        val code = """
            class A {
            fun load() = 1
            val a = 1
            val b = 2
            fun save() = 1
            val c = 3
            }
        """
        val found = findings(code)

        assertThat(found.map { it.entity.location.source.line }).containsExactly(3, 4, 6)
        assertThat(found.map { it.entity.signature })
            .containsExactly("A\$position a", "A\$position b", "A\$position c")
    }

    @Test
    fun `a function that is wrong for another reason keeps its own finding, and no other function gets one`() {
        val visibility = """
            private fun help() = 1
            fun load() = 1
            val a = 1
            fun save() = 1
        """
        assertThat(identities("class A {\n$visibility\n}")).containsExactly("A\$position help()", "A\$position a")

        val overload = """
            fun load() = 1
            val a = 1
            fun save() = 1
            fun load(id: Int) = id
        """
        assertThat(identities("class A {\n$overload\n}")).containsExactly("A\$position a", "A\$overload load(Int)")

        val region = """
            // region Work
            private fun help() = 1
            fun load() = 1
            // endregion
            val a = 1
        """
        assertThat(identities("class A {\n$region\n}")).containsExactly("A\$region content help()", "A\$position a")

        val useCase = """
            package com.example.core.usecase
            interface UseCase { fun execute() }
            class A : UseCase {
                private fun help() = 1
                val a = 1
                override fun execute() = Unit
            }
        """
        assertThat(identities(useCase).map { it.substringAfter('$') }).containsExactly("position a", "position execute()")
    }

    @Test
    fun `a private overload next to its public one is not out of place because a late property stands between them`() {
        val body = "private fun load(id: Int) = id\nval a = 1\nfun load() = load(1)"

        assertThat(identities("class A {\n$body\n}")).containsExactly("A\$position a")
    }

    @Test
    fun `reports a late property inside a region, and moves it out`() {
        val body = """
            // region Search
            fun find() = 1
            val a = 1
            private fun help() = 1
            // endregion
        """

        assertThat(messages("class A {\n$body\n}")).singleElement().asString()
            .startsWith("`a`, a property, stands below `find()`, a public function, in `A`.")
            .endsWith("Fix: move `a` to the top of the class, which keeps the order of the initialization.")
    }

    @Test
    fun `reports a late property below a region of functions, and deletes the region that the move empties`() {
        val body = """
            // region Search
            fun find() = 1
            private fun help() = 1
            // endregion
            // region State
            val a = 1
            // endregion
        """

        assertThat(messages("class A {\n$body\n}")).singleElement().asString()
            .startsWith("`a`, a property, stands below `help()`, a private function, in `A`.")
            .endsWith(
                "Fix: move `a` to the top of the class, which keeps the order of the initialization, " +
                    "and delete the region `State`, which is then empty.",
            )
    }

    @Test
    fun `a helper that has to leave the start of a region makes no property late`() {
        val body = """
            // region Search
            private fun help() = 1
            val a = 1
            fun find() = 1
            // endregion
        """

        assertThat(identities("class A {\n$body\n}")).containsExactly("A\$region content help()")
    }

    @Test
    fun `a secondary constructor above a property counts as a function`() {
        val code = """
            class A(id: Int) {
            constructor() : this(1)
            val a = 1
            val b = 1
            }
        """

        assertThat(messages(code)).hasSize(2).first().asString()
            .startsWith("`a`, a property, stands below the secondary constructor in `A`.")
    }

    @Test
    fun `a nested type above a property is still the one to move`() {
        val code = """
            class A {
            val a = 1
            class Args
            val b = 1
            fun load() = 1
            val c = 1
            }
        """
        assertThat(identities(code))
            .containsExactly("A\$position Args", "A\$position c")
    }

    @Test
    fun `offers to move one property up instead of several types down`() {
        val code = """
            val a = 1
            class One
            class Two
            val b = 1
        """
        assertThat(fixes(code)).hasSize(2).allMatch {
            it.endsWith("Or move `b` up to the other properties, which keeps the order of the initialization.")
        }
        val other = """
            val a = 1
            class One
            class Two
            val b = 1
            fun load() = 1
        """
        assertThat(fixes(other)).hasSize(2).noneMatch { "Or move" in it }
    }

    @Test
    fun `works in a companion object, a named object and an interface`() {
        val code = """
            class Host {
                companion object {
                    fun create() = Host()
                    private const val LIMIT = 1
                }
            }
            object Registry {
                fun load() = 1
                val a = 1
            }
            interface Screen {
                fun act()
                val state: Int
            }
        """

        assertThat(identities(code))
            .containsExactlyInAnyOrder("Host.Companion\$position LIMIT", "Registry\$position a", "Screen\$position state")
        assertThat(messages(code).first()).contains("in the companion object of `Host`")
    }

    @Test
    fun `says nothing with the check of the initialization off`() {
        val code = """
            class A {
                fun load() = 1
                val a = 1
                val String.shout get() = uppercase()
                init { }
            }
        """

        assertThat(messages(code)).hasSize(2)
        assertThat(messages(code, "checkInitialization")).isEmpty()
    }

    @Test
    fun `an extension getter stands anywhere and needs no types`() {
        val code = """
            class Editor {
                val String.first get() = 1
                private val state = 1
                fun save() = state.isActive
                private val Int.isActive: Boolean
                    get() = this > 0
                fun load() = 1
                private var Int.half: Int
                    get() = this / 2
                    set(value) = println(value)
                override val Int.label: String get() = ""
                private fun help() = 1
                class Args
                private val Int.last get() = 1
                companion object {
                    fun of() = 1
                    val Int.twice get() = this * 2
                }
                val Int.end get() = 1
            }
            object Names {
                fun of() = 1
                val Int.twice get() = this * 2
            }
        """

        assertThat(messages(code)).isEmpty()
    }

    @Test
    fun `an extension property with a delegate and an ordinary computed one still belong at the top`() {
        val code = """
            class A {
                fun load() = 1
                val String.size by Sizes
                val Int.size by Sizes
                val isEmpty get() = true
            }
        """

        assertThat(identities(code)).containsExactly("A\$position String.size", "A\$position Int.size", "A\$position isEmpty")
        assertThat(messages(code).first()).startsWith("`String.size`, a property, stands below")
    }

    @Test
    fun `an extension getter separates no overloads`() {
        assertThat(fixes("fun load() = 1\nval Int.half get() = this / 2\nfun load(id: Int) = id")).isEmpty()
        assertThat(fixes("private fun load(id: Int) = id\nval Int.half get() = this / 2\nfun load() = 1")).isEmpty()
    }

    @Test
    fun `an extension getter in a region changes nothing there and moves with the region`() {
        val inside = "val Int.half get() = this / 2"
        val valid = """
            // region Search
            $inside
            fun find() = 1
            $inside
            private fun help() = 1
            // endregion
        """
        assertThat(fixes(valid)).isEmpty()
        assertThat(fixes("// region Names\n$inside\n// endregion")).isEmpty()

        val helperFirst = """
            // region Search
            $inside
            private fun help() = 1
            fun find() = 1
            // endregion
        """
        assertThat(identities("class A {\n$helperFirst\n}")).containsExactly("A\$region content help()")

        val moving = """
            // region Work
            private fun help() = 1
            $inside
            // endregion
            fun load() = 1
        """
        listOf(emptyArray(), arrayOf("checkInitialization")).forEach { off ->
            assertThat(messages("class A {\n$moving\n}", *off)).singleElement().asString()
                .endsWith("Fix: move the region `Work` below `load()`.")
        }
    }

    @Test
    fun `keeps a region that still holds an extension getter`() {
        val body = """
            fun load() = 1
            fun save() = 1
            // region Pages
            fun load(id: Int) = id
            val Int.half get() = 1
            // endregion
        """

        assertThat(fixes(body)).containsExactly("move `load(Int)` directly below `load()`.")
    }

    @Test
    fun `both decisions hold in one class`() {
        val code = """
            class Editor {
                private val state = 1
                fun save() = state.isActive
                private val Int.isActive get() = this > 0
                fun load() = 1
                val title = "Editor"
            }
        """

        assertThat(messages(code)).singleElement().asString().startsWith("`title`, a property, stands below `load()`, a public function,")
    }

    private fun fixes(body: String) = messages("class A {\n${body.trimIndent()}\n}").map { it.substringAfter("Fix: ") }

    private fun identities(code: String) = findings(code).map { it.entity.signature }

    private fun messages(code: String, vararg off: String) = findings(code, *off).map { it.message }

    private fun findings(code: String, vararg off: String): List<Finding> = withoutClasspath(code.trimIndent()) { file ->
        ClassMemberOrder(TestConfig(*off.map { it to false }.toTypedArray())).visitFile(file, LanguageVersionSettingsImpl.DEFAULT)
    }

    private companion object {
        const val SPLIT = "Why: properties and `init` blocks run from top to bottom, so a reader must see them together."
    }
}
