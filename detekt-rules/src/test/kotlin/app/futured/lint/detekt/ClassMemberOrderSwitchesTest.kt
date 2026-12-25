package app.futured.lint.detekt

import app.futured.lint.detekt.layout.withoutClasspath
import dev.detekt.test.TestConfig
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.kotlin.config.LanguageVersionSettingsImpl
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

/** What each switch of [ClassMemberOrder] turns off, and what the rest of the rule still says then. */
class ClassMemberOrderSwitchesTest {

    /** One problem of each part of the order, each in a class of its own, and the two parts that have no switch. */
    private val oneOfEach = """
        package com.example.core.usecase
        interface UseCase { fun execute() }

        class Initialization { val a = 1; class Early; val b = a }
        class Functions { private fun help() = 1; fun load() = help() }
        class Types { companion object; class Args }
        class Overloads { fun load() = 1; fun find() = 1; fun load(id: Int) = id }
        class EntryPoint : UseCase { private fun help() = Unit; override fun execute() = help() }
        class Marker {
            // region
            fun load() = 1
            // endregion
        }
        class Content {
            // region Work
            private fun help() = 1
            fun load() = help()
            internal fun reset() = 1
            // endregion
        }
    """

    private val always = listOf("Content", "Content", "Marker")

    @ParameterizedTest
    @CsvSource(
        "checkInitialization, Initialization",
        "checkFunctionOrder, Functions",
        "checkTypePlacement, Types",
        "checkOverloads, Overloads",
        "checkUseCaseEntryPoint, EntryPoint",
    )
    fun `a switch silences its own part and no other`(switch: String, silent: String) {
        val parts = listOf("Initialization", "Functions", "Types", "Overloads", "EntryPoint")
        // A type between two properties is ignored as well when types are.
        val alsoSilent = if (switch == "checkTypePlacement") listOf("Initialization") else emptyList()

        assertThat(classesWithFindings(oneOfEach)).containsExactlyInAnyOrderElementsOf(parts + always)
        assertThat(classesWithFindings(oneOfEach, switch))
            .containsExactlyInAnyOrderElementsOf(parts - silent - alsoSilent.toSet() + always)
    }

    @Test
    fun `with all switches off only the markers and the content of regions are left`() {
        assertThat(classesWithFindings(oneOfEach, *ALL)).containsExactlyInAnyOrderElementsOf(always)
    }

    @Test
    fun `ignores state wherever it stands, and leaves it there when the region around it moves`() {
        val state = """
            class A {
                fun load() = 1
                val a = 1
                class Args
                constructor(id: Int)
                init { }
            }
        """
        assertThat(messages(state, "checkInitialization")).isEmpty()

        val region = """
            class A {
                // region Work
                private fun help() = 1
                val a = 1
                constructor(id: Int)
                class Args
                // endregion
                fun load() = 1
                fun find() = 1
            }
        """
        assertThat(messages(region, "checkInitialization")).containsExactly(
            "The region `Work`, a group of private functions, stands above `find()`, a public function, in `A`. " +
                "Why: a class reads from its entry points to its details, so a reader misses a member that is out of this order. " +
                "Fix: move the region `Work` without `a`, the secondary constructor and `Args` directly below `find()`.",
            "`Args`, a nested type, stands above `find()`, a public function, in `A`. " +
                "Why: a class reads from its entry points to its details, so a reader misses a member that is out of this order. " +
                "Fix: move `Args` directly below `find()`, after the region `Work`, which also goes there.",
        )
    }

    @Test
    fun `a region that holds an ignored property is not empty when its functions leave`() {
        val code = """
            class A {
                fun load() = 1
                fun find() = 1
                // region Work
                val a = 1
                fun load(id: Int) = id
                // endregion
            }
        """
        assertThat(messages(code, "checkInitialization")).singleElement().asString()
            .endsWith("Fix: move `load(Int)` directly below `load()`.")
    }

    @Test
    fun `functions and their regions have any order, but stay between the properties and the types`() {
        val anyOrder = """
            interface Contract { fun onClick() }
            class A : Contract {
                val a = 1
                private fun help() = 1
                // region Contract
                override fun onClick() = Unit
                // endregion
                internal fun reset() = 1
                // region Work
                fun load() = 1
                // endregion
                class Args
            }
        """
        assertThat(messages(anyOrder, "checkFunctionOrder")).isEmpty()

        val between = """
            class A {
                private fun help() = 1
                val a = 1
                class Args
                internal fun reset() = 1
                fun load() = 1
            }
        """
        assertThat(messages(between, "checkFunctionOrder")).containsExactly(
            "`a`, a property, stands below `help()`, a private function, in `A`. $WITHOUT_FUNCTION_ORDER " +
                "Fix: move `a` to the top of the class, which keeps the order of the initialization.",
            "`Args`, a nested type, stands above `load()`, a public function, in `A`. $WITHOUT_FUNCTION_ORDER " +
                "Fix: move `Args` below `load()`.",
        )
    }

    @Test
    fun `a function that leaves its region goes below the functions and above the types, in any order of the functions`() {
        val code = """
            class A {
                val a = 1
                // region Work
                fun load() = 1
                internal fun reset() = 1
                // endregion
                private fun help() = 1
                class Args
            }
        """
        assertThat(messages(code, "checkFunctionOrder")).containsExactly(
            "`reset()`, an internal function, is in the region `Work` of `A`, which holds public functions. " +
                "Why: a region is one group for one kind of caller, so a reader does not expect functions of another visibility in it. " +
                "Fix: move `reset()` out of the region `Work`, below `help()`, or into a region of its own.",
        )
        val fixed = code.replace("internal fun reset() = 1", "")
            .replace("private fun help() = 1", "private fun help() = 1\ninternal fun reset() = 1")
        assertThat(messages(fixed, "checkFunctionOrder")).isEmpty()
    }

    @Test
    fun `no message needs a region for helpers when functions have any order`() {
        val code = """
            class A {
                // region
                fun load() = 1
                // endregion
            }
        """
        assertThat(messages(code).single()).contains("only a named one may keep helpers next to their operation")
        assertThat(messages(code, "checkFunctionOrder").single()).contains("Why: a reader finds a group by its name. Fix: ")
    }

    @Test
    fun `without an order of the functions only one of the same visibility separates overloads`() {
        val code = """
            class A {
                fun load() = help()
                private fun help() = 1
                fun load(id: Int) = id
                fun find() = 1
                fun load(name: String) = name
            }
        """
        assertThat(messages(code, "checkFunctionOrder")).singleElement().asString()
            .startsWith("`load(String)` is separated from its overload `load(Int)`")
            .endsWith("Fix: move `load(String)` directly below `load(Int)`.")
    }

    @Test
    fun `ignores types wherever they stand, and moves them along with the region around them`() {
        val code = """
            class A {
                companion object
                val a = 1
                // region Work
                private fun help() = 1
                class Args
                // endregion
                fun load() = 1
                fun find() = 1
            }
        """
        assertThat(messages(code, "checkTypePlacement")).singleElement().asString().endsWith("Fix: move the region `Work` below `find()`.")
    }

    @Test
    fun `sends nothing beyond the types it ignores`() {
        val code = """
            interface Contract { fun onClick() }
            class A : Contract {
                private fun help() = 1
                fun load() = 1
                fun find() = 1
                override fun onClick() = Unit
                companion object
            }
        """
        assertThat(messages(code).single()).contains("Fix: move `help()` above the companion object")
        assertThat(messages(code, "checkTypePlacement").single()).contains("Fix: move `help()` below `onClick()`")
    }

    @Test
    fun `names no overload as a place when overloads may stand apart`() {
        val code = """
            class A {
                private fun save() = 1
                fun load() = 1
                fun find() = 1
                internal fun sync() = 1
                fun load(id: Int) = id
                private fun load(name: String) = name
            }
        """
        assertThat(messages(code, "checkOverloads").map { it.substringAfter("Fix: move ").substringBefore(", or") })
            .containsExactly(
                "`save()` directly below `load(String)`, after `sync()`, which also goes there",
                "`sync()` directly below `load(String)`.",
            )
    }

    @Test
    fun `without the check of the entry point, execute is an override outside a region that nobody judges`() {
        val code = """
            package com.example.core.usecase
            interface UseCase { fun execute() }
            class A : UseCase {
                private fun help() = 1
                override fun execute() = Unit
                fun load() = 1
            }
        """
        val message = messages(code, "checkUseCaseEntryPoint").single()
        assertThat(message).startsWith("`help()`, a private function, stands above `load()`, a public function,")
        // A use case needs no region for its interface, so no fix may ask for one.
        assertThat(message).doesNotContain("in the regions of their interfaces")
    }

    @Test
    fun `execute stays first when the other functions have any order`() {
        val code = """
            package com.example.core.usecase
            interface UseCase { fun execute() }
            class A : UseCase {
                private fun help() = 1
                fun load() = 1
                override fun execute() = Unit
            }
        """
        assertThat(messages(code, "checkFunctionOrder")).singleElement().asString()
            .startsWith("`execute()` is not the first function of the use case `A`.").endsWith("Fix: move `execute()` above `help()`.")
        assertThat(messages(code, "checkFunctionOrder", "checkUseCaseEntryPoint")).isEmpty()
    }

    private fun classesWithFindings(code: String, vararg off: String) =
        findings(code, *off).map { it.entity.signature.substringBefore('$').substringAfterLast('.') }

    private fun messages(code: String, vararg off: String) = findings(code, *off).map { it.message }

    private fun findings(code: String, vararg off: String) = withoutClasspath(code) { file ->
        ClassMemberOrder(TestConfig(*off.map { it to false }.toTypedArray())).visitFile(file, LanguageVersionSettingsImpl.DEFAULT)
    }

    private companion object {
        val ALL = arrayOf("checkInitialization", "checkFunctionOrder", "checkTypePlacement", "checkOverloads", "checkUseCaseEntryPoint")
        const val WITHOUT_FUNCTION_ORDER = "Why: a class reads from its state through its functions to its nested types, " +
            "so a reader misses a member that is out of this order."
    }
}
