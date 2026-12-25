package app.futured.lint.detekt

import app.futured.lint.detekt.layout.withTypes
import app.futured.lint.detekt.layout.withoutClasspath
import dev.detekt.api.Finding
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.kotlin.config.LanguageVersionSettingsImpl
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class ClassMemberOrderTest {

    private val markedExample = """
        class Search {
            // region Search
            fun findByName(query: String) = normalize(query)
            private fun normalize(query: String) = query.trim().lowercase()

            fun findByCode(code: String) = compact(code)
            private fun compact(code: String) = code.replace("-", "")
            // endregion
        }
    """

    private val useCase = """
        package com.example.core.usecase

        interface UseCase<A, T> { suspend fun execute(args: A): T }
    """

    @Nested
    inner class Sections {

        @Test
        fun `allows the full order`() {
            val code = """
                interface Contract { val title: String; fun onClick() }
                interface Other { fun onOther() }
                abstract class Base { open fun onStart() = Unit; protected open fun onCreate() = Unit }

                class Everything(private val seed: Int) : Base(), Contract, Other {
                    private val _state = seed
                    val state = _state
                    init { println(state) }
                    override val title = "title"
                    val lazyValue by lazy { 1 }
                    var computed: Int
                        get() = 1
                        set(value) = println(value)
                    init { println(title) }
                    val String.shout get() = uppercase()

                    constructor() : this(1)
                    constructor(text: String) : this(text.length)

                    fun load() = Unit
                    override fun onStart() = Unit
                    fun String.twice() = this + this
                    override fun toString() = ""

                    // region Contract
                    override fun onClick() = Unit
                    private fun click() = Unit
                    // endregion

                    // region Other
                    override fun onOther() = Unit
                    // endregion

                    protected fun forSubclasses() = Unit
                    internal fun forModule() = Unit
                    override fun onCreate() = Unit

                    private fun helper() = Unit
                    private fun String.helper() = this

                    data class Args(val id: String)
                    interface Actions { fun act() }
                    object Nested

                    companion object { const val LIMIT = 1 }
                }

                enum class Kind(val code: Int) {
                    ONE(1) {
                        private fun helper() = Unit
                        override fun label() = "one"
                    },
                    TWO(2);

                    val double = code * 2
                    open fun label() = name
                    companion object { fun of(code: Int) = entries.first { it.code == code } }
                }
            """

            assertThat(messages(code)).isEmpty()
        }

        @Test
        fun `reports the init block that a function cuts off, with the move that keeps its order`() {
            val code = """
                class Feed {
                    private val items = mutableListOf<String>()
                    fun refresh() = items.clear()
                    init { refresh() }
                    fun load() = Unit
                }
            """

            assertThat(messages(code)).containsExactly(
                "The `init` block stands below `refresh()`, a public function, in `Feed`. " +
                    "Why: properties and `init` blocks run from top to bottom, so a reader must see them together. " +
                    "Fix: move the `init` block up to the other properties, which keeps the order of the initialization.",
            )
        }

        @Test
        fun `reports the late property and never the functions, however many there are`() {
            val code = """
                class Feed {
                    val a = 1
                    fun one() = a
                    fun two() = a
                    val late = 2
                }
            """

            val messages = messages(code)
            assertThat(messages).singleElement().asString().startsWith("`late`, a property, stands below `two()`, a public function,")
                .contains("move `late` up to the other properties")
        }

        @Test
        fun `moves a late property together with the late ones above it`() {
            val code = """
                class Feed {
                    companion object {
                        fun one() = LATE
                        fun two() = LATE
                        fun three() = LATER
                        const val LATE = 1
                        const val LATER = 2
                    }
                }
            """

            assertThat(messages(code)).hasSize(2).allMatch { "in the companion object of `Feed`" in it }.last().asString().endsWith(
                "Fix: move the 2 properties and `init` blocks from `LATE` to `LATER`, in their order, to the top of the class, " +
                    "which keeps the order of the initialization.",
            )
        }

        @Test
        fun `keeps silent about the order of properties, init blocks and functions within their sections`() {
            val code = """
                class Feed {
                    val exposed get() = backing
                    init { println("first") }
                    private val backing = 1
                    internal val other = 2
                    fun zebra() = 1
                    fun apple() = 2
                    protected fun p() = 1
                    internal fun i() = 1
                    protected fun q() = 1
                }
            """

            assertThat(messages(code)).isEmpty()
        }

        @Test
        fun `reports each section that is in the wrong place`() {
            assertMoves("private fun help() = 1\nfun load() = 1", "`help()` -> below `load()`")
            assertMoves("private fun help() = 1\ninternal fun sync() = 1", "`help()` -> below `sync()`")
            assertMoves("internal fun sync() = 1\nfun load() = 1", "`sync()` -> below `load()`")
            assertMoves("fun load() = 1\nconstructor(x: Int)", "`load()` -> below the secondary constructor")
            assertMoves("class Args\nfun load() = 1", "`Args` -> below `load()`")
            assertMoves("companion object\nfun load() = 1", "the companion object -> below `load()`")
            assertMoves("companion object\nclass Args", "the companion object -> below `Args`")
            assertMoves("companion object\nval x = 1", "the companion object -> below `x`")
        }

        @Test
        fun `suggests the smallest move, up when one member is too low`() {
            assertMoves("private fun a() = 1\nprivate fun b() = 1\nfun load() = 1", "`load()` -> above `a()`")
        }

        @Test
        fun `gives two entries for two problems in one class`() {
            assertMoves(
                """
                    companion object { val x = 1 }
                    private fun help() = 1
                    fun load() = 1
                    fun save() = 1
                """,
                "the companion object directly -> below `save()`, after `help()`, which also goes there",
                "`help()` directly -> below `save()`",
            )
        }

        @Test
        fun `checks interfaces, named objects, companions and nested types, each on its own`() {
            val code = """
                interface Screen {
                    fun act()
                    val state: Int
                }
                object Registry {
                    private fun help() = 1
                    fun load() = help()
                    class Nested {
                        private fun help() = 1
                        fun load() = help()
                    }
                }
                class Host {
                    companion object {
                        fun create() = Host()
                        private const val LIMIT = 1
                    }
                }
            """

            assertThat(findings(code).map { it.entity.signature }).containsExactlyInAnyOrder(
                "Screen\$position state",
                "Registry\$position help()",
                "Registry.Nested\$position help()",
                "Host.Companion\$position LIMIT",
            )
        }

        @Test
        fun `skips local classes, anonymous objects and enum entries`() {
            val code = """
                enum class Kind {
                    ONE { private fun a() = 1; override fun label() = "" ; val x = 1 };
                    abstract fun label(): String
                }
                fun top() {
                    class Local { private fun a() = 1; fun b() = 1 }
                    val anonymous = object { private fun a() = 1; fun b() = 1 }
                }
            """

            assertThat(messages(code)).isEmpty()
        }

        @Test
        fun `reports a member at its name`() {
            val finding = findings(
                """
                class A {
                    /** Doc. */
                    private fun help() = 1
                    fun load() = 1
                }
            """,
            ).single()

            assertThat(finding.entity.location.source.line to finding.entity.location.source.column).isEqualTo(3 to 17)
        }
    }

    @Nested
    inner class Regions {

        @Test
        fun `a named region may keep each helper next to its operation, without it the first helper is reported`() {
            assertThat(messages(markedExample)).isEmpty()

            val plain = markedExample.lines().filterNot { "region" in it }.joinToString("\n")
            assertThat(messages(plain)).containsExactly(
                "`normalize()`, a private function, stands above `findByCode()`, a public function, in `Search`. " +
                    "Why: a class reads from its state through its entry points to its details, " +
                    "so a reader misses a member that is out of this order. " +
                    "Fix: move `normalize()` below `findByCode()`, or put it below the function it helps and wrap both in " +
                    "`// region <Name>` and `// endregion`.",
            )
        }

        @Test
        fun `allows consecutive groups and a private-only group`() {
            assertMoves(
                """
                // region Search
                fun find() = trim()
                private fun trim() = 1
                // endregion
                // region Sync
                fun sync() = push()
                private fun push() = 1
                // endregion
                fun plain() = 1
                // region Internal
                internal fun reset() = clear()
                private fun clear() = 1
                // endregion
                // region Helpers
                private fun a() = 1
                private fun b() = 1
                // endregion
                """,
            )
        }

        @Test
        fun `a region out of place is one finding for the whole block`() {
            assertMoves(
                """
                    // region Helpers
                    private fun a() = 1
                    private fun b() = 1
                    // endregion
                    fun load() = 1
                """,
                "the region `Helpers` -> below `load()`",
            )
            val code = """
                class A {
                // region Helpers
                private fun a() = 1
                // endregion
                fun load() = 1
                }
            """
            assertThat(findings(code).single().entity.location.source.line).isEqualTo(2)
        }

        @Test
        fun `describes a region by its section, also when it starts with a helper`() {
            val code = """
                class A {
                    private fun help() = 1
                    private fun other() = 1
                    // region Search
                    private fun trim() = 1
                    fun find() = trim()
                    // endregion
                }
            """

            assertThat(messages(code).first())
                .startsWith("The region `Search`, a group of public functions, stands below `help()`, a private function, in `A`.")
        }

        @Test
        fun `a generic region hides no section violation`() {
            val whole = """
                // region All
                companion object
                val a = 1
                fun load() = 1
                internal fun sync() = 1
                val b = 1
                // endregion
            """

            assertThat(findings("class A {\n$whole\n}").map { it.entity.signature }).containsExactlyInAnyOrder(
                "A\$position companion object",
                "A\$position b",
                "A\$region content sync()",
            )
        }

        @Test
        fun `a region does not hide a nested type, a companion object or a constructor between its functions`() {
            assertFixes(
                """
                // region Search
                fun load() = Unit
                class Args
                fun save() = Unit
                // endregion
                """,
                "move `Args` below the region `Search`",
                """
                // region Search
                fun load() = Unit
                fun save() = Unit
                // endregion
                class Args
                """,
            )
            assertFixes(
                """
                // region Search
                fun load() = help()
                companion object
                private fun help() = Unit
                // endregion
                """,
                "move the companion object below the region `Search`",
                """
                // region Search
                fun load() = help()
                private fun help() = Unit
                // endregion
                companion object
                """,
            )
            assertFixes(
                """
                // region Search
                fun load() = Unit
                constructor(text: String)
                // endregion
                """,
                "move the secondary constructor above the region `Search`",
                """
                constructor(text: String)
                // region Search
                fun load() = Unit
                // endregion
                """,
            )
        }

        @Test
        fun `names the constructor when the class has more than one`() {
            assertMoves(
                """
                fun load() = 1
                constructor(id: Int)
                constructor(text: String)
                """,
                "`load()` -> below `constructor(String)`",
            )
            assertMoves(
                """
                constructor(id: Int)
                fun load() = 1
                fun save() = 1
                constructor(text: String)
                """,
                "`constructor(String)` -> above `load()`",
            )
        }

        @Test
        fun `says where a member in a region stands, and keeps silent about one that is in its place there`() {
            val code = """
                class A {
                    // region Search
                    fun load() = Unit
                    class Args
                    fun save() = Unit
                    private fun help() = Unit
                    companion object
                    // endregion
                }
            """

            assertThat(messages(code)).singleElement().asString()
                .startsWith("`Args`, a nested type, stands above `help()`, a private function, in `A`.")
        }

        @Test
        fun `an interface region does not hide a nested type either`() {
            val code = """
                interface Actions { fun onClick(); fun onBack() }
                class A : Actions {
                    // region Actions
                    override fun onClick() = Unit
                    class Args
                    override fun onBack() = Unit
                    // endregion
                }
            """

            assertThat(moves(code)).containsExactly("`Args` -> below the region `Actions`")
        }

        @Test
        fun `moves a late property or init block out of its region`() {
            assertFixes(
                """
                // region Search
                fun refresh() = Unit
                init { refresh() }
                // endregion
                """,
                "move the `init` block to the top of the class, which keeps the order of the initialization",
                """
                init { refresh() }
                // region Search
                fun refresh() = Unit
                // endregion
                """,
            )
            assertFixes(
                """
                // region Search
                fun one() = help()
                private fun help() = Unit
                val a = 1
                fun two() = Unit
                // endregion
                """,
                "move `a` to the top of the class, which keeps the order of the initialization",
                """
                val a = 1
                // region Search
                fun one() = help()
                private fun help() = Unit
                fun two() = Unit
                // endregion
                """,
            )
        }

        @Test
        fun `leaves the other members of a region in their place when its functions have to move`() {
            assertFixes(
                """
                // region Search
                val a = 1
                fun find() = Unit
                // endregion
                val b = 1
                """,
                "move `b` up to the other properties, which keeps the order of the initialization",
                """
                // region Search
                val a = 1
                val b = 1
                fun find() = Unit
                // endregion
                """,
            )
            assertFixes(
                """
                // region Search
                val a = 1
                private fun find() = Unit
                // endregion
                fun load() = Unit
                """,
                "move the region `Search` without `a` below `load()`",
                """
                val a = 1
                fun load() = Unit
                // region Search
                private fun find() = Unit
                // endregion
                """,
            )
        }

        @Test
        fun `checks the content of a region inside a region`() {
            assertFixes(
                """
                // region Work
                fun load() = Unit
                // region Save
                private fun one() = Unit
                private fun two() = Unit
                fun save() = Unit
                // endregion
                // endregion
                """,
                "move `one()` and `two()` below `save()`",
                """
                // region Work
                fun load() = Unit
                // region Save
                fun save() = Unit
                private fun one() = Unit
                private fun two() = Unit
                // endregion
                // endregion
                """,
            )
            val both = """
                class A {
                // region Work
                // region Save
                private fun help() = 1
                fun save() = 1
                // endregion
                // endregion
                }
            """
            assertThat(messages(both)).singleElement().asString().contains("starts the region `Save`")
            val section = """
                class A {
                // region Work
                fun load() = 1
                // region Sync
                internal fun sync() = 1
                // endregion
                // endregion
                }
            """
            assertThat(messages(section)).singleElement().asString()
                .contains("`sync()`, an internal function, is in the region `Work`")
                .endsWith("or into a region of its own, and delete the region `Sync`, which is then empty.")
        }

        @Test
        fun `checks the feature groups in an interface region`() {
            val code = """
                interface Actions { fun onClick(); fun onBack() }
                class A : Actions {
                    // region Actions
                    // region Clicks
                    private fun click() = Unit
                    override fun onClick() = click()
                    // endregion
                    override fun onBack() = Unit
                    // endregion
                }
            """

            assertThat(moves(code)).containsExactly("`click()` -> below `onClick()`")
        }

        @Test
        fun `says which region it means when one stands inside another of its name`() {
            val code = """
                class A {
                    // region Work
                    // region Work
                    fun load() = 1
                    class Args
                    // endregion
                    fun save() = 1
                    // endregion
                }
            """

            assertThat(messages(code)).singleElement().asString().endsWith("Fix: move `Args` below the outer region `Work`.")
        }

        @Test
        fun `says which region it means when two have one name`() {
            val code = """
                class A {
                    // region Work
                    private fun help() = 1
                    // endregion
                    // region Work
                    fun load() = 1
                    // endregion
                }
            """

            assertThat(moves(code))
                .containsExactly("the region `Work` that starts with `help()` -> below the region `Work` that starts with `load()`")
        }

        @Test
        fun `the hint to use a region says that the operation comes first`() {
            assertThat(
                messages(
                    """
                class A {
                private fun help() = 1
                fun load() = help()
                }
            """,
                ),
            ).singleElement().asString()
                .endsWith("or put it below the function it helps and wrap both in `// region <Name>` and `// endregion`.")
        }

        @Test
        fun `says to delete a region that the move empties`() {
            assertFixes(
                """
                // region Types
                class Args
                // endregion
                fun load() = Unit
                """,
                "move `Args` below `load()`, and delete the region `Types`, which is then empty",
                """
                fun load() = Unit
                class Args
                """,
            )
        }

        @Test
        fun `sends no function into a region it does not belong to`() {
            val actions = "interface Actions { val title: String; fun onClick() }"
            assertFixes(
                """
                fun load() = Unit
                // region Actions
                override val title = ""
                override fun onClick() = Unit
                // endregion
                """,
                "move `title` to the top of the class, which keeps the order of the initialization",
                """
                override val title = ""
                fun load() = Unit
                // region Actions
                override fun onClick() = Unit
                // endregion
                """,
                header = "$actions\nclass A : Actions",
            )
            assertFixes(
                """
                fun load() = Unit
                // region State
                val a = 1
                // endregion
                """,
                "move `a` to the top of the class, which keeps the order of the initialization, " +
                    "and delete the region `State`, which is then empty",
                """
                val a = 1
                fun load() = Unit
                """,
            )
            assertFixes(
                """
                private fun help() = Unit
                // region Search
                fun find() = Unit
                fun save() = Unit
                class Args
                // endregion
                """,
                "move `help()` below the region `Search`, and `Args` out of that region, below `help()`",
                """
                // region Search
                fun find() = Unit
                fun save() = Unit
                // endregion
                private fun help() = Unit
                class Args
                """,
            )
        }

        @Test
        fun `reports a helper before its operation and a second section inside a region`() {
            val code = """
                class A {
                    // region Search
                    private fun trim() = 1
                    fun find() = trim()
                    protected fun reset() = 1
                    // endregion
                }
            """

            assertThat(messages(code)).satisfiesExactly(
                { assertThat(it).startsWith("`trim()`, a private function, starts the region `Search` in `A`.") },
                { assertThat(it).startsWith("`reset()`, a protected function, is in the region `Search` of `A`, which holds public") },
            )
        }

        @Test
        fun `reports a malformed marker once, at the marker, and not the helpers it leaves without a region`() {
            val body = """
                fun a() = x()
                private fun x() = 1
                fun b() = y()
                private fun y() = 1
            """

            assertThat(
                messages(
                    """
                class A {
                // region Search
                $body
                }
            """,
                ),
            ).singleElement().asString()
                .startsWith("The region `Search` in `A` is never closed.")
            assertThat(
                messages(
                    """
                class A {
                $body
                // endregion
                }
            """,
                ),
            ).singleElement().asString()
                .startsWith("This `// endregion` in `A` closes no region.")
            assertThat(
                messages(
                    """
                class A {
                // region
                $body
                // endregion
                }
            """,
                ),
            ).singleElement().asString()
                .startsWith("This region in `A` has no name.")
            assertThat(
                messages(
                    """
                class A {
                // region Search
                $body
                // endregion Find
                }
            """,
                ),
            ).singleElement().asString()
                .startsWith("The region `Search` in `A` is closed as `Find`.")
            assertThat(
                findings(
                    """
                class A {
                val x = 1
                // region
                // endregion
                }
            """,
                ).single().entity.location.source.line,
            ).isEqualTo(3)
        }

        @Test
        fun `a malformed marker hides no other violation`() {
            assertThat(
                messages(
                    """
                class A {
                // region Search
                internal fun a() = 1
                fun b() = 1
                val x = 1
                }
            """,
                ),
            ).hasSize(3)
        }

        @Test
        fun `leaves markers at file scope to the file rule`() {
            assertThat(
                messages(
                    """
                // region
                class A {
                    fun a() = 1
                }
                // endregion Other
            """,
                ),
            ).isEmpty()
        }
    }

    @Nested
    inner class Overloads {

        @Test
        fun `reports an overload that another function separates`() {
            val code = """
                class A {
                fun find(id: Int) = 1
                fun load() = 1
                fun find(name: String) = 1
                fun String.find(id: Int) = 1
                }
            """

            assertThat(messages(code)).containsExactly(
                "`find(String)` is separated from its overload `find(Int)` in `A`. " +
                    "Why: a reader who finds one overload takes it for the only one. " +
                    "Fix: move `find(String)` directly below `find(Int)`.",
            )
        }

        @Test
        fun `a private overload next to its public one is out of place with a type between them, but not with an init block`() {
            assertFixes(
                """
                    val page = 1
                    private fun load(id: Int) = id
                    init { load() }
                    fun load() = load(1)
                """,
                "move the `init` block up to the other properties, which keeps the order of the initialization",
                """
                    val page = 1
                    init { load() }
                    private fun load(id: Int) = id
                    fun load() = load(1)
                """,
            )
            assertMoves(
                """
                    private fun load(id: Int) = id
                    class Args
                    fun load() = load(1)
                    fun save() = 1
                """,
                "`load(Int)` directly -> below `save()`",
                "`Args` directly -> below `save()`, after `load(Int)`, which also goes there",
            )
        }

        @Test
        fun `reports overloads that a region boundary and another function separate`() {
            assertMoves(
                """
                // region Search
                fun find() = 1
                fun refresh() = 1
                // endregion
                fun find(id: Int) = id
                """,
                "`find(Int)` directly -> below `find()`",
            )
        }

        @Test
        fun `moves an overload with the private one next to it, in one finding`() {
            assertFixes(
                """
                    val x = 1
                    fun load() = load(1)
                    private fun load(id: Int) = id
                    val y = 1
                """,
                "move `y` up to the other properties, which keeps the order of the initialization",
                """
                    val x = 1
                    val y = 1
                    fun load() = load(1)
                    private fun load(id: Int) = id
                """,
            )
            assertFixes(
                "fun load() = load(1)\nprivate fun load(id: Int) = id\nconstructor(text: String)",
                "move `load()` and `load(Int)` below the secondary constructor",
                "constructor(text: String)\nfun load() = load(1)\nprivate fun load(id: Int) = id",
            )
            assertFixes(
                "class Args\nfun load() = load(1)\nprivate fun load(id: Int) = id",
                "move `Args` below `load(Int)`",
                "fun load() = load(1)\nprivate fun load(id: Int) = id\nclass Args",
            )
        }

        @Test
        fun `moves every overload that is separated, with its helpers, and deletes the region this empties`() {
            assertFixes(
                """
                fun load() = 1
                fun save() = 1
                // region Pages
                fun load(id: Int) = id
                fun load(name: String) = name
                // endregion
                """,
                "move `load(Int)` and `load(String)` directly below `load()`, and delete the region `Pages`, which is then empty",
                """
                fun load() = 1
                fun load(id: Int) = id
                fun load(name: String) = name
                fun save() = 1
                """,
            )
            assertFixes(
                """
                // region One
                fun load() = 1
                // endregion
                fun save() = 1
                // region Two
                fun load(id: Int) = help(id)
                private fun help(id: Int) = id
                fun sync() = 1
                // endregion
                """,
                "move `load(Int)` and `help()` directly below `load()`",
                """
                // region One
                fun load() = 1
                fun load(id: Int) = help(id)
                private fun help(id: Int) = id
                // endregion
                fun save() = 1
                // region Two
                fun sync() = 1
                // endregion
                """,
            )
        }

        @Test
        fun `moves an overload into the region where another one has its helpers`() {
            assertFixes(
                """
                fun load() = 1
                fun save() = 1
                // region Pages
                fun load(id: Int) = help(id)
                private fun help(id: Int) = id
                // endregion
                """,
                "move `load()` directly above `load(Int)`",
                """
                fun save() = 1
                // region Pages
                fun load() = 1
                fun load(id: Int) = help(id)
                private fun help(id: Int) = id
                // endregion
                """,
            )
        }

        @Test
        fun `sends an overload that is out of place to the others`() {
            assertFixes(
                """
                    fun load() = 1
                    fun save() = 1
                    private fun help() = 1
                    private fun trim() = 1
                    fun load(id: Int) = id
                """,
                "move `load(Int)` directly below `load()`",
                """
                    fun load() = 1
                    fun load(id: Int) = id
                    fun save() = 1
                    private fun help() = 1
                    private fun trim() = 1
                """,
            )
        }

        @Test
        fun `puts overloads with an internal one next to a region of public functions, not into it`() {
            assertFixes(
                """
                // region Load
                fun load() = 1
                // endregion
                fun save() = 1
                fun load(id: Int) = id
                internal fun load(name: String) = name
                """,
                "move `load(Int)` and `load(String)` directly below the region `Load`",
                """
                // region Load
                fun load() = 1
                // endregion
                fun load(id: Int) = id
                internal fun load(name: String) = name
                fun save() = 1
                """,
            )
            assertFixes(
                """
                // region Load
                fun load() = 1
                fun sync() = 1
                // endregion
                fun save() = 1
                fun load(id: Int) = id
                internal fun load(name: String) = name
                """,
                "move `load(Int)` and `load(String)` directly above the region `Load`",
                """
                fun load(id: Int) = id
                internal fun load(name: String) = name
                // region Load
                fun load() = 1
                fun sync() = 1
                // endregion
                fun save() = 1
                """,
            )
        }

        @Test
        fun `splits overloads with an internal one when both sides of the region would separate them`() {
            assertFixes(
                """
                // region Load
                fun open() = 1
                fun load() = 1
                fun sync() = 1
                // endregion
                fun load(id: Int) = id
                internal fun load(name: String) = name
                fun save() = 1
                """,
                "move `load(Int)` directly below `load()`, and `load(String)` below `save()`",
                """
                // region Load
                fun open() = 1
                fun load() = 1
                fun load(id: Int) = id
                fun sync() = 1
                // endregion
                fun save() = 1
                internal fun load(name: String) = name
                """,
            )
        }

        @Test
        fun `puts no overloads above a region that starts with a property`() {
            val code = """
                class A {
                    // region Load
                    val x = 1
                    fun load() = 1
                    fun sync() = 1
                    // endregion
                    fun save() = 1
                    fun load(id: Int) = id
                    internal fun load(name: String) = name
                }
            """

            assertThat(
                messages(code).single(),
            ).endsWith("Fix: move `load(Int)` directly below `load()`, and `load(String)` below `save()`.")
        }

        @Test
        fun `reports the overloads that a region separates once it is in its place`() {
            assertMoves(
                """
                fun load() = 1
                fun sync() = 1
                private fun help() = 1
                private fun trim() = 1
                // region Work
                fun save() = 1
                fun load(id: Int) = id
                // endregion
                """,
                "the region `Work` -> above `help()`",
                "`load(Int)` directly -> below `load()`",
            )
            assertMoves(
                """
                // region Work
                fun load() = 1
                fun save() = 1
                fun load(id: Int) = id
                // endregion
                constructor(text: String)
                """,
                "the region `Work` -> below the secondary constructor",
                "`load(Int)` directly -> below `load()`",
            )
        }

        @Test
        fun `an overload that is out of place stays out of a region when it has an internal one`() {
            assertFixes(
                """
                // region Load
                fun load() = 1
                // endregion
                private fun help() = 1
                private fun trim() = 1
                fun load(id: Int) = id
                internal fun load(name: String) = name
                """,
                "move `load(Int)` and `load(String)` directly below the region `Load`",
                """
                // region Load
                fun load() = 1
                // endregion
                fun load(id: Int) = id
                internal fun load(name: String) = name
                private fun help() = 1
                private fun trim() = 1
                """,
            )
        }

        @Test
        fun `an override with an unknown owner does not hide the private overload next to it`() {
            val code = """
                import lib.Base
                class Store : Base() {
                    val first = 1
                    override fun load() = Unit
                    private fun load(id: Int) = id
                    val last = 1
                }
            """

            assertThat(untyped(code).single().message).startsWith("`last`, a property, stands below `load(Int)`, a private function,")
                .endsWith("Fix: move `last` up to the other properties, which keeps the order of the initialization.")
        }

        @Test
        fun `messages and identities tell a vararg and generic bounds apart`() {
            val code = """
                class A {
                    private fun add(name: String) = name
                    private fun add(vararg names: String) = names
                    private fun <T : Number> add(item: T) = item
                    private fun <T : CharSequence> add(item: T) = item
                    fun a() = 1
                    fun b() = 1
                    fun c() = 1
                    fun d() = 1
                    fun e() = 1
                }
            """
            val labels = listOf("add(String)", "add(vararg String)", "<T : Number> add(T)", "<T : CharSequence> add(T)")

            assertThat(moves(code)).containsExactlyElementsOf(labels.map { "`$it` -> below `e()`" })
            assertThat(findings(code).map { it.entity.signature }).containsExactlyElementsOf(labels.map { "A\$position $it" })
        }

        @Test
        fun `leaves overloads in interface regions alone`() {
            val code = """
                interface Actions { fun find(id: Int); fun close() }
                class A : Actions {
                    fun find() = 1
                    fun save() = 1
                    // region Actions
                    override fun close() = Unit
                    override fun find(id: Int) = Unit
                    // endregion
                }
            """

            assertThat(messages(code)).isEmpty()
        }

        @Test
        fun `keeps a private overload next to its public one, or with the other helpers`() {
            assertMoves("fun load() = load(1)\nprivate fun load(page: Int) = page\nfun save() = 1")
            assertMoves("fun load() = load(1)\nfun save() = 1\nprivate fun load(page: Int) = page")
        }
    }

    @Nested
    inner class Interfaces {

        private val contracts = """
            interface Actions { fun onClick() }
            interface Other { fun onOther() }
        """

        @Test
        fun `reports the position of an interface region against the other sections`() {
            val code = """
                $contracts
                class A : Actions {
                    private fun help() = 1
                    // region Actions
                    override fun onClick() = Unit
                    private fun click() = 1
                    // endregion
                    internal fun sync() = 1
                }
                class B : Actions {
                    // region Actions
                    override fun onClick() = Unit
                    // endregion
                    fun load() = 1
                    fun save() = 1
                }
            """

            assertThat(moves(code)).containsExactly("`help()` -> below `sync()`", "the region `Actions` -> below `save()`")
        }

        @Test
        fun `leaves the order, content and labels of interface regions to the interface rule`() {
            val code = """
                $contracts
                class A : Actions, Other {
                    // region Other
                    private fun help() = 1
                    override fun onOther() = Unit
                    fun own() = 1
                    // endregion
                    // region Clicks
                    override fun onClick() = Unit
                    private fun click() = 1
                    // endregion
                    internal fun sync() = 1
                }
            """

            assertThat(messages(code)).isEmpty()
        }

        @Test
        fun `an override outside its region is not reported and moves no other member`() {
            val code = """
                $contracts
                class A : Actions, Other {
                    val a = 1
                    override fun onClick() = Unit
                    val b = 1
                    fun load() = 1
                    private fun help() = 1
                    override fun onOther() = Unit
                }
            """

            assertThat(messages(code)).isEmpty()
        }

        @Test
        fun `a region with the label of two interfaces is ambiguous, so its content is not judged`() {
            val one = "package one\ninterface Listener { fun onOne() }"
            val two = "package two\ninterface Listener { fun onTwo() }"
            val code = """
                class A : one.Listener, two.Listener {
                    private fun help() = 1
                    // region Listener
                    override fun onOne() = Unit
                    private fun first() = 1
                    fun own() = 1
                    override fun onTwo() = Unit
                    // endregion
                    internal fun sync() = 1
                }
            """

            assertThat(moves(code, one, two)).containsExactly("`help()` -> below `sync()`")
        }

        @Test
        fun `a delegated interface keeps an explicit override in its region`() {
            val code = """
                interface A { fun close() }
                interface B { fun close() }
                class C(d: A) : A by d, B {
                    // region A
                    override fun close() = Unit
                    // endregion
                    fun load() = 1
                }
            """

            assertThat(moves(code)).containsExactly("the region `A` -> below `load()`")
        }

        @Test
        fun `an ordinary interface with one method has no use case exception`() {
            val code = """
                interface Runner { fun execute() }
                class A : Runner {
                    private fun help() = 1
                    override fun execute() = Unit
                }
            """

            assertThat(messages(code)).isEmpty()
        }

        @Test
        fun `a superclass override follows the visibility it resolves to`() {
            val code = """
                abstract class Base { open fun onStart() = Unit; protected open fun onCreate() = Unit }
                class A : Base() {
                    override fun onCreate() = Unit
                    override fun onStart() = Unit
                    private fun help() = 1
                    override fun toString() = ""
                }
            """

            assertThat(moves(code)).containsExactly(
                "`onCreate()` directly -> below `toString()`",
                "`help()` directly -> below `toString()`, after `onCreate()`, which also goes there",
            )
        }

        @Test
        fun `a region that starts with an interface region stands where that belongs`() {
            val code = """
                $contracts
                class A : Actions {
                    internal fun sync() = 1
                    // region Implementation
                    // region Actions
                    override fun onClick() = Unit
                    // endregion
                    // endregion
                }
            """

            assertThat(moves(code)).containsExactly("`sync()` -> below the region `Implementation`")
        }

        @Test
        fun `a late property below a region inside a region goes above both`() {
            assertFixes(
                before = """
                    // region Save
                    internal fun save() = 1
                    // region Actions
                    override fun onClick() = Unit
                    // endregion
                    val x = 1
                    // endregion
                """,
                fix = "move `x` to the top of the class, which keeps the order of the initialization",
                after = """
                    val x = 1
                    // region Save
                    internal fun save() = 1
                    // region Actions
                    override fun onClick() = Unit
                    // endregion
                    // endregion
                """,
                header = "interface Actions { fun onClick() }\nclass A : Actions",
            )
        }

        @Test
        fun `late properties in a region and in one inside it all go above both`() {
            assertAllFixes(
                before = """
                    // region Save
                    internal fun save() = 1
                    // region Actions
                    val x = 1
                    override fun onClick() = Unit
                    // endregion
                    val y = 1
                    // endregion
                """,
                fixes = listOf(
                    "move `x` to the top of the class, which keeps the order of the initialization",
                    "move the 2 properties and `init` blocks from `x` to `y`, in their order, to the top of the class, " +
                        "which keeps the order of the initialization",
                ),
                after = """
                    val x = 1
                    val y = 1
                    // region Save
                    internal fun save() = 1
                    // region Actions
                    override fun onClick() = Unit
                    // endregion
                    // endregion
                """,
                header = "interface Actions { fun onClick() }\nclass A : Actions",
            )
        }

        @Test
        fun `a late property goes next to the first one, also in a region inside a region`() {
            assertFixes(
                before = """
                    // region Work
                    // region Save
                    fun save() = help()
                    // endregion
                    private fun help() = 1
                    val x = 1
                    // endregion
                """,
                fix = "move `x` to the top of the class, which keeps the order of the initialization",
                after = """
                    val x = 1
                    // region Work
                    // region Save
                    fun save() = help()
                    // endregion
                    private fun help() = 1
                    // endregion
                """,
            )
            assertFixes(
                before = """
                    // region Work
                    // region Save
                    val x = 1
                    fun save() = help()
                    // endregion
                    private fun help() = 1
                    val y = 1
                    // endregion
                """,
                fix = "move `y` up to the other properties, which keeps the order of the initialization",
                after = """
                    // region Work
                    // region Save
                    val x = 1
                    val y = 1
                    fun save() = help()
                    // endregion
                    private fun help() = 1
                    // endregion
                """,
            )
        }

        @Test
        fun `moves the property when the functions above it have two places to go`() {
            assertFixes(
                before = """
                    // region Work
                    fun save() = 1
                    // region Data
                    private fun help() = 1
                    val x = 1
                    // endregion
                    fun load() = 1
                    // endregion
                """,
                fix = "move `x` to the top of the class, which keeps the order of the initialization",
                after = """
                    val x = 1
                    // region Work
                    fun save() = 1
                    // region Data
                    private fun help() = 1
                    // endregion
                    fun load() = 1
                    // endregion
                """,
            )
        }

        @Test
        fun `moves the property when its own region also holds a helper or a type`() {
            listOf("private fun help() = 1", "class Args").forEach { other ->
                val code = """
                    class A {
                        // region Work
                        fun save() = 1
                        // region Data
                        val x = 1
                        $other
                        // endregion
                        // endregion
                    }
                """

                assertThat(messages(code).first())
                    .endsWith("Fix: move `x` to the top of the class, which keeps the order of the initialization.")
            }
        }

        @Test
        fun `gives the constructor below a function a finding of its own, next to the late property`() {
            assertAllFixes(
                before = """
                    fun load() = 1
                    // region Work
                    val x = 1
                    constructor() : this(1)
                    internal fun save() = 1
                    // endregion
                """,
                fixes = listOf(
                    "move `x` to the top of the class, which keeps the order of the initialization",
                    "move the secondary constructor above `load()`",
                ),
                after = """
                    val x = 1
                    constructor() : this(1)
                    fun load() = 1
                    // region Work
                    internal fun save() = 1
                    // endregion
                """,
                header = "class A(id: Int)",
            )
        }

        @Test
        fun `moves the constructor at the start of a region above the function before that region`() {
            assertAllFixes(
                before = """
                    fun load() = 1
                    val x = 1
                    // region Work
                    constructor() : this(1)
                    fun save() = 1
                    // endregion
                """,
                fixes = listOf(
                    "move `x` to the top of the class, which keeps the order of the initialization",
                    "move the secondary constructor above `load()`",
                ),
                after = """
                    val x = 1
                    constructor() : this(1)
                    fun load() = 1
                    // region Work
                    fun save() = 1
                    // endregion
                """,
                header = "class A(id: Int)",
            )
        }

        @Test
        fun `says where a function of another section goes when it leaves its region`() {
            fun fix(vararg rest: String): String {
                val region = listOf("// region Work", "fun load() = 1", "internal fun sync() = 1", "// endregion")
                return messages((listOf("class A {") + region + rest + "}").joinToString("\n")).single().substringAfter("Fix: ")
            }
            val out = "move `sync()` out of the region `Work`"

            assertThat(fix("class Args")).isEqualTo("$out, below the region `Work`, or into a region of its own.")
            assertThat(fix("fun save() = 1", "private fun help() = 1"))
                .isEqualTo("$out, below `save()`, or into a region of its own.")
            assertThat(fix("internal fun open() = 1", "internal fun sync(id: Int) = 1", "internal fun trim() = 1"))
                .isEqualTo("$out, directly below `sync(Int)`, or into a region of its own.")
            val types = arrayOf("// region Save", "fun save() = 1", "// region Types", "class Args", "// endregion", "// endregion")
            assertThat(fix(*types)).isEqualTo(
                "$out, below the region `Save`, and `Args` out of the region `Save`, below `sync()`, " +
                    "and delete the region `Types`, which is then empty.",
            )
        }

        @Test
        fun `sends no constructor below the functions of a region inside its region`() {
            val code = """
                class A(id: Int) {
                    init { }
                    // region Work
                    constructor() : this(1)
                    private fun help() = 1
                    // region Save
                    val x = 1
                    fun save() = help()
                    // endregion
                    // endregion
                }
            """

            assertThat(messages(code).map { it.substringAfter("Fix: ") }).containsExactlyInAnyOrder(
                "move `help()` below `save()`.",
                "move `x` up to the other properties, which keeps the order of the initialization.",
            )
        }

        @Test
        fun `tells two regions with one name apart by a member with a name`() {
            val code = """
                class A {
                    // region Work
                    init { }
                    val x = 1
                    // endregion
                    fun load() = 1
                    // region Work
                    init { }
                    val y = 1
                    // endregion
                }
            """

            assertThat(messages(code)).hasSize(2).allMatch { "delete the region `Work` that starts with `y`" in it }
        }

        @Test
        fun `tells two regions with one name and only init blocks apart`() {
            val code = """
                class A {
                    // region Work
                    init { }
                    // endregion
                    fun load() = 1
                    // region Work
                    init { }
                    // endregion
                }
            """

            assertThat(messages(code)).singleElement().asString()
                .contains("delete the region `Work` that starts with the final `init` block")
        }

        @Test
        fun `a helper that has to leave the start of a region does not misplace a constructor`() {
            val code = """
                class A(val id: Int) {
                    // region Save
                    private fun help() = 1
                    constructor() : this(1)
                    fun save() = help()
                    // endregion
                }
            """

            assertThat(moves(code)).containsExactly("`help()` -> below `save()`")
        }
    }

    /** The texts have to hold for the whole report. `PrintedFixTest` applies them to many classes. */
    @Nested
    inner class PrintedFixes {
        @Test
        fun `speaks of interface overrides only when an interface surely declares one`() {
            val body = """
                override fun onOpen() = help()
                private fun help() = Unit
                override fun onClose() = trim()
                private fun trim() = Unit
                internal fun sync() = 1
            """

            val message = untyped("class A : Missing {\n${body.trimIndent()}\n}").single().message

            assertThat(message).endsWith("Fix: move `sync()` above `help()`.")
        }

        @Test
        fun `names no order for extensions of different receivers but one for overloads`() {
            val helpers = List(4) { "private fun help$it() = 1" }.joinToString("\n")
            val body = """
                $helpers
                fun String.map(id: Int) = id
                fun Int.map(id: Long) = id
                fun String.map(id: Boolean) = id
            """

            assertThat(messages("class A {\n$body\n}").map { it.substringAfter("Fix: ") }).containsExactly(
                "move `String.map(Int)` directly above `help0()`, before `String.map(Boolean)`, which also goes there.",
                "move `Int.map(Long)` directly above `help0()`, before `String.map(Int)` and `String.map(Boolean)`, which also go there.",
                "move `String.map(Boolean)` directly above `help0()`.",
                "move `String.map(Boolean)` directly above `help0()`.",
            )
        }

        @Test
        fun `counts no private overload among the public functions`() {
            val helpers = List(6) { "private fun help$it() = 1" }.joinToString("\n")
            val functions = """
                fun load() = 1
                fun save() = 1
                fun find() = 1
                fun sync() = 1
                private fun sync(id: Int) = id
            """

            assertThat(fixes("$helpers\n$functions\nconstructor(id: Int)").last()).isEqualTo(
                "move the secondary constructor directly above `help0()`, " +
                    "before `load()`, `save()`, `find()` and `sync()`, which also go there.",
            )
        }

        @Test
        fun `keeps the entries of an enum class at the start`() {
            val inRegion = """
                enum class A {
                    // region Work
                    ONE, TWO;
                    private fun help() = 1
                    // endregion
                    fun load() = 1
                    fun save() = 1
                }
            """
            assertThat(messages(inRegion).single()).endsWith("Fix: move the region `Work` without the enum entries below `save()`.")

            val late = """
                enum class A {
                    ONE, TWO;
                    fun load() = 1
                    fun save() = 1
                    val state = 1
                }
            """
            assertThat(messages(late)).allMatch {
                it.endsWith("Fix: move `state` up, directly below the enum entries, which keeps the order of the initialization.")
            }
        }

        @Test
        fun `sends a function out of its region when the region moves too`() {
            val body = """
                constructor(id: Int) : this()
                // region Work
                internal fun help() = 1
                val state = 1
                fun load() = 1
                // endregion
                constructor(name: String) : this()
            """

            assertThat(messages("class A() {\n${body.trimIndent()}\n}").map { it.substringAfter("Fix: ") })
                .contains(
                    "move `help()` out of the region `Work`, directly below `constructor(String)`, " +
                        "after the region `Work`, which also goes there, or into a region of its own.",
                )
        }

        @Test
        fun `moves the property and not the functions, next to a type that has to go to the end`() {
            val body = """
                companion object { const val LIMIT = 1 }
                val first = 1
                fun load() = 1
                fun save() = 1
                fun find() = 1
                val second = 2
            """

            val all = fixes(body)

            assertThat(all.first()).startsWith("move the companion object ").doesNotContain("Or move")
            assertThat(all.drop(1))
                .containsExactly("move `second` up to the other properties, which keeps the order of the initialization.")
        }

        @Test
        fun `sends the companion object below interface overrides without a region`() {
            val body = """
                companion object { const val LIMIT = 1 }
                val first = 1
                fun load() = 1
                override fun onOpen() = Unit
                override fun onClose() = Unit
            """

            assertThat(fixes(body)).containsExactly("move the companion object to the end of the class, below `onClose()`.")
        }

        @Test
        fun `says where the overrides belong that an internal function passes`() {
            val body = """
                override fun onOpen() = help()
                private fun help() = Unit
                override fun onClose() = trim()
                private fun trim() = Unit
                internal fun sync() = 1
            """

            assertThat(fixes(body)).containsExactly(
                "move `sync()` above `help()`. The interface overrides below it belong above it, in the regions of their interfaces.",
            )
        }

        @Test
        fun `gives all that go to one place an order`() {
            val body = """
                // region Actions
                override fun onOpen() = Unit
                override fun onClose() = Unit
                // endregion
                private fun help() = 1
                private fun trim() = 1
                fun load() = 1
                fun save() = 1
                fun find() = 1
                fun sync() = 1
            """

            assertThat(fixes(body).map { it.substringBefore(", or put it") }).containsExactly(
                "move the region `Actions` directly below `sync()`.",
                "move `help()` directly below `sync()`, after the region `Actions`, which also goes there",
                "move `trim()` directly below `sync()`, after the region `Actions`, which also goes there",
            )
        }

        @Test
        fun `counts the functions in a long list`() {
            val helpers = List(7) { "private fun help$it() = 1" }.joinToString("\n")
            val functions = """
                fun load() = 1
                fun save() = 1
                fun find() = 1
                fun sync() = 1
            """

            assertThat(fixes("$helpers\n$functions\nconstructor(id: Int)").last()).isEqualTo(
                "move the secondary constructor directly above `help0()`, before the 4 public functions, which also go there.",
            )
        }

        @Test
        fun `says nothing about initialization when the property below runs nothing`() {
            fun body(late: String) = "val first = 1\nprivate fun help() = 1\n$late"

            listOf("private val second get() = help()", "private lateinit var second: String").forEach { late ->
                assertThat(messages(klass(body(late)))).singleElement().asString()
                    .startsWith("`second`, a property, stands below `help()`, a private function, in `A`.")
                    .doesNotContain(
                        "initialization",
                    ).doesNotContain("run from top to bottom").endsWith("Fix: move `second` up to the other properties.")
            }
            listOf("private val second = help()", "private val second by lazy { help() }", "init { help() }").forEach { late ->
                assertThat(messages(klass(body(late)))).singleElement().asString()
                    .contains("run from top to bottom").endsWith("up to the other properties, which keeps the order of the initialization.")
            }
        }

        private fun fixes(body: String) = messages(klass(body.trimIndent())).map { it.substringAfter("Fix: ") }

        private fun klass(body: String) = """
            interface Actions { fun onOpen() = Unit; fun onClose() = Unit }
            class A : Actions {
                $body
            }
        """
    }

    @Nested
    inner class UseCases {

        @Test
        fun `allows execute first, then helpers and Args`() {
            val code = """
                class GetUserUseCase(private val id: Int) : com.example.core.usecase.UseCase<GetUserUseCase.Args, Int> {
                    private val offset = 1
                    override suspend fun execute(args: Args) = add(args.id)
                    private fun add(value: Int) = value + offset + id
                    data class Args(val id: Int)
                }
            """

            assertThat(messages(code, useCase)).isEmpty()
        }

        @Test
        fun `reports execute when another function comes first`() {
            val code = """
                class GetUserUseCase : com.example.core.usecase.UseCase<Unit, Int> {
                    private fun help() = 1
                    override suspend fun execute(args: Unit) = help()
                }
            """

            assertThat(messages(code, useCase)).containsExactly(
                "`execute()` is not the first function of the use case `GetUserUseCase`. " +
                    "Why: it is the only way in, so a reader starts there and reads the helpers after it. " +
                    "Fix: move `execute()` above `help()`.",
            )
        }

        @Test
        fun `a late execute goes to a place that is right before and after its helpers move`() {
            val code = """
                class A : com.example.core.usecase.UseCase<Unit, Int> {
                    private fun help() = 1
                    val id = 1
                    override suspend fun execute(args: Unit) = help()
                }
            """

            assertThat(messages(code, useCase).map { it.substringAfter("Fix: ").substringBefore(". Or") }).containsExactly(
                "move `id` to the top of the class, which keeps the order of the initialization.",
                "move `execute()` above `help()`.",
            )
        }

        @Test
        fun `a late execute leaves no empty region and enters none`() {
            val header = "class A : com.example.core.usecase.UseCase<Unit, Int> {"
            fun fixes(body: String) = messages("$header\n${body.trimIndent()}\n}", useCase).map { it.substringAfter("Fix: ") }

            val alone = """
                private fun help() = 1
                // region Run
                override suspend fun execute(args: Unit) = help()
                // endregion
            """
            assertThat(fixes(alone))
                .containsExactly("move `execute()` above `help()`, and delete the region `Run`, which is then empty.")

            val belowRegion = """
                // region Helpers
                private fun help() = 1
                // endregion
                override suspend fun execute(args: Unit) = help()
            """
            assertThat(fixes(belowRegion)).containsExactly("move `execute()` above the region `Helpers`.")
            val fixed = """
                override suspend fun execute(args: Unit) = help()
                // region Helpers
                private fun help() = 1
                // endregion
            """
            assertThat(fixes(fixed)).isEmpty()
        }

        @Test
        fun `reports Args above execute and execute between the properties`() {
            val args = """
                class A : com.example.core.usecase.UseCase<Unit, Int> {
                class Args
                override suspend fun execute(args: Unit) = 1
                }
            """
            assertThat(moves(args, useCase)).containsExactly("`Args` -> below `execute()`")

            val split = """
                class A : com.example.core.usecase.UseCase<Unit, Int> {
                val a = 1
                override suspend fun execute(args: Unit) = 1
                val b = 1
                }
            """
            assertThat(messages(split, useCase)).singleElement().asString()
                .startsWith("`b`, a property, stands below `execute()`, a public function,")
        }

        @Test
        fun `an interface that extends a contract is no use case`() {
            val code = """
                interface Refresh : com.example.core.usecase.UseCase<Unit, Int> {
                    fun help() = 1
                    override suspend fun execute(args: Unit) = help()
                }
            """

            assertThat(messages(code, useCase)).isEmpty()
        }

        @Test
        fun `a second interface or a voluntary region brings the general rule back`() {
            val code = """
                interface Closeable { fun close() }
                class Two : com.example.core.usecase.UseCase<Unit, Int>, Closeable {
                    private fun help() = 1
                    override suspend fun execute(args: Unit) = help()
                    override fun close() = Unit
                }
                class WithRegion : com.example.core.usecase.UseCase<Unit, Int> {
                    private fun help() = 1
                    // region UseCase
                    override suspend fun execute(args: Unit) = help()
                    // endregion
                }
            """

            assertThat(moves(code, useCase)).containsExactly("`help()` -> below the region `UseCase`")
        }
    }

    @Nested
    inner class WithoutTypes {

        @Test
        fun `skips overrides with an unknown owner and still checks the rest`() {
            val code = """
                import lib.Actions
                import lib.Base
                import com.example.core.usecase.UseCase

                class A : Base(), Actions {
                    val a = 1
                    fun load() = 1
                    val b = 1
                    private fun help() = 1
                    override fun onCreate() = Unit
                    override fun onClick() = Unit
                    fun save() = 1
                }
                class B : UseCase<Unit, Unit> {
                    private fun help() = Unit
                    override suspend fun execute(args: Unit) = help()
                }
            """

            assertThat(untyped(code).map { it.entity.signature }).containsExactly("A\$position b", "A\$position help()")
        }

        @Test
        fun `reports the region of an interface that does not resolve`() {
            val code = """
                import lib.Screen

                class A : Screen.Actions {
                    internal fun sync() = 1
                    // region Screen.Actions
                    override fun onClick() = Unit
                    // endregion
                }
            """

            assertThat(untyped(code).map { it.entity.signature }).containsExactly("A\$position sync()")
        }

        @Test
        fun `a class with only secondary constructors may have a superclass, so its overrides are unknown`() {
            val code = """
                import lib.Base

                class A : Base {
                    private fun help() = 1
                    override fun onCreate() = Unit
                    constructor() : super()
                }
            """

            assertThat(untyped(code).map { it.entity.signature }).containsExactly("A\$position help()")
            assertThat(untyped(code).single().message).endsWith("Fix: move `help()` below the secondary constructor.")
        }

        @Test
        fun `survives code that does not compile`() {
            val code = """
                class A : Unknown<, B by {
                    fun () = 1
                    override fun
                    val
                    // region
                    init
                }
                class : Foo { private fun a() = 1; fun b() = 1 }
            """

            assertThat(untyped(code)).isNotNull()
        }
    }

    @Nested
    inner class Identity {

        private val twoProblems = """
            private fun a(x: Int) = x
            private fun a(x: String) = x
            fun load() = 1
            fun save() = 1
            fun sync() = 1
        """

        @Test
        fun `two overloads out of place have two identities`() {
            assertThat(identities("class A {\n$twoProblems\n}")).containsExactly("A\$position a(Int)", "A\$position a(String)")
        }

        @Test
        fun `equal classes in two packages have two identities`() {
            val code = """
                class A {
                private fun a() = 1
                fun load() = 1
                }
            """

            assertThat(identities("package com.one\n\n$code")).containsExactly("com.one.A\$position a()")
            assertThat(identities("package com.two\n\n$code")).containsExactly("com.two.A\$position a()")
        }

        @Test
        fun `an unrelated edit changes no identity`() {
            val before = identities("class A {\n$twoProblems\n}")

            assertThat(
                identities(
                    """
                class A {
                /** Doc. */
                @Suppress("X") $twoProblems
                }
            """,
                ),
            ).isEqualTo(before)
            assertThat(
                identities(
                    """
                class A {
                val x = 1
                $twoProblems
                private fun other() = 1
                class Args
                }
            """,
                ),
            ).isEqualTo(before)
            assertThat(
                identities(
                    """
                class A {
                fun first() = 1
                $twoProblems
                }
            """,
                ),
            ).isEqualTo(before)
            val otherBodies = twoProblems.replace(" = x", " = x + x")
            assertThat(identities("class A {\n$otherBodies\n}")).isEqualTo(before)
        }

        @Test
        fun `a new problem next to an old one adds an entry and keeps the old one`() {
            val edited =
                identities(
                    """
                class A {
                $twoProblems
                companion object
                class Args
                }
            """,
                )

            assertThat(edited).containsExactly("A\$position a(Int)", "A\$position a(String)", "A\$position companion object")
        }

        @Test
        fun `regions with the same name have different identities`() {
            val code = """
                class A {
                    // region Helpers
                    private fun a() = 1
                    // endregion
                    // region Helpers
                    private fun b() = 1
                    // endregion
                    fun load() = 1
                    fun save() = 1
                    fun sync() = 1
                }
            """

            val both = arrayOf("A\$position region Helpers a()", "A\$position region Helpers b()")
            assertThat(identities(code)).containsExactly(*both)
            val swapped = code.replace("a()", "c()").replace("b()", "a()").replace("c()", "b()")
            assertThat(identities(swapped)).containsExactly(*both.reversedArray())
            val firstIsRight = code.replace("private fun a()", "fun a()")
            assertThat(identities(firstIsRight)).containsExactly("A\$position region Helpers b()")
        }

        @Test
        fun `a second region with the name keeps the identity of the first`() {
            fun helpers(name: String) = "// region Helpers\nprivate fun $name() = 1\n// endregion"
            val one = listOf("class A {", helpers("a"), "fun load() = 1", "fun save() = 1").joinToString("\n")
            val two = one + "\n" + helpers("b")

            assertThat(identities("$one\n}")).containsExactly("A\$position region Helpers a()")
            assertThat(identities("$two\n}")).containsExactly("A\$position region Helpers a()")
            assertThat(messages("$one\n}").single()).startsWith("The region `Helpers`, a group of private functions,")
        }

        private fun identities(code: String) = findings(code).map { it.entity.signature }
    }

    private fun assertMoves(body: String, vararg expected: String) {
        assertThat(moves("open class A {\n${body.trimIndent()}\n}")).containsExactly(*expected)
    }

    /** The body [before] has one finding with this [fix], and [after] is what the fix leads to. */
    private fun assertFixes(before: String, fix: String, after: String, header: String = "class A") =
        assertAllFixes(before, listOf(fix), after, header)

    private fun assertAllFixes(before: String, fixes: List<String>, after: String, header: String = "class A") {
        val found = messages("$header {\n${before.trimIndent()}\n}")
        assertThat(found.map { it.substringAfter("Fix: ") }).containsExactlyElementsOf(fixes.map { "$it." })
        assertThat(messages("$header {\n${after.trimIndent()}\n}")).isEmpty()
    }

    /** Each finding as `what -> where`, read from the fix in its message. */
    private fun moves(code: String, vararg dependencies: String): List<String> = messages(code, *dependencies).map { message ->
        val fix = message.substringAfter("Fix: move ").removeSuffix(".").substringBefore(", or ")
        val direction = Regex(" (below|above) ").find(fix)
        checkNotNull(direction) { message }
        fix.substring(0, direction.range.first) + " -> " + fix.substring(direction.range.first + 1)
    }

    private fun messages(code: String, vararg dependencies: String) = findings(code, *dependencies).map { it.message }

    private fun findings(code: String, vararg dependencies: String): List<Finding> =
        withTypes(code, *dependencies) { ClassMemberOrder().visitFile(it, LanguageVersionSettingsImpl.DEFAULT) }

    private fun untyped(code: String): List<Finding> =
        withoutClasspath(code) { ClassMemberOrder().visitFile(it, LanguageVersionSettingsImpl.DEFAULT) }
}
