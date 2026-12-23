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
        fun `reports the one function that splits the initialization, with the move that keeps its order`() {
            val code = """
                class Feed {
                    private val items = mutableListOf<String>()
                    fun refresh() = items.clear()
                    init { refresh() }
                    fun load() = Unit
                }
            """

            assertThat(messages(code)).containsExactly(
                "`refresh()` splits the initialization of `Feed`. " +
                    "Why: properties and `init` blocks run from top to bottom, so a reader must see them together. " +
                    "Fix: move `refresh()` below the final `init` block, and keep the properties and `init` blocks in their order.",
            )
        }

        @Test
        fun `reports the functions and never a property or an init block, however many there are`() {
            val code = """
                class Feed {
                    val a = 1
                    fun one() = a
                    fun two() = a
                    val late = 2
                }
            """

            val messages = messages(code)
            assertThat(messages.map { it.substringBefore(" splits") }).containsExactly("`one()`", "`two()`")
            assertThat(messages).allMatch { it.contains("move `late` up to the other properties") }
        }

        @Test
        fun `offers to move a few late properties together`() {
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

            assertThat(messages(code)).hasSize(3).allMatch {
                "in the companion object of `Feed`" in it &&
                    it.endsWith(
                        "Or move the 2 properties and `init` blocks from `LATE` on, in their order, to the top of the class, " +
                            "which keeps the order of the initialization.",
                    )
            }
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
                "the companion object -> below `save()`",
                "`help()` -> below `save()`",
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
                "Screen\$position act()",
                "Registry\$position help()",
                "Registry.Nested\$position help()",
                "Host.Companion\$position create()",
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
                    "Fix: move `normalize()` below `findByCode()`, or wrap it and the function it helps in " +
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
                "A\$position region All",
                "A\$region content sync()",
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

            assertThat(moves(code)).containsExactly("`onCreate()` -> below `toString()`", "`help()` -> below `toString()`")
        }

        @Test
        fun `an interface region nested in a generic one keeps its own section`() {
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

            assertThat(moves(code)).containsExactly("`sync()` -> below the region `Actions`")
        }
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
            assertThat(moves(split, useCase))
                .containsExactly("`execute()` -> below `b`, and keep the properties and `init` blocks in their order")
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

            assertThat(untyped(code).map { it.entity.signature }).containsExactly("A\$position load()", "A\$position help()")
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

            assertThat(identities(code)).containsExactly("A\$position region Helpers", "A\$position region Helpers #2")
        }

        private fun identities(code: String) = findings(code).map { it.entity.signature }
    }

    private fun assertMoves(body: String, vararg expected: String) {
        assertThat(moves("open class A {\n${body.trimIndent()}\n}")).containsExactly(*expected)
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
