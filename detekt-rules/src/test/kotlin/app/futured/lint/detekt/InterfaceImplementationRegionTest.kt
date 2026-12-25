package app.futured.lint.detekt

import app.futured.lint.detekt.layout.withTypes
import app.futured.lint.detekt.layout.withoutClasspath
import dev.detekt.api.Finding
import dev.detekt.test.TestConfig
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.kotlin.config.LanguageVersionSettingsImpl
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class InterfaceImplementationRegionTest {

    private val contracts = """
        interface Screen {
            interface Actions { fun onOpen(); fun onSearch(query: String); fun onClose() }
            interface SuspendActions { suspend fun refresh() }
        }
        interface Named { val title: String }
        interface Closing { fun onClose() }
        abstract class Base { open fun onStart() = Unit; protected open fun onCreate() = Unit }
    """

    private val useCase = """
        package com.example.core.usecase

        interface UseCase<A, T> { suspend fun execute(args: A): T }
    """

    @Nested
    inner class Missing {

        @Test
        fun `allows the example of the issue`() {
            assertClean(
                "abstract class A : Screen.Actions, Screen.SuspendActions",
                """
                    fun start() = Unit

                    // region Screen.Actions
                    override fun onSearch(query: String) = search(query.trim())
                    private fun search(query: String) = println(query)
                    // endregion

                    // region Screen.SuspendActions
                    override suspend fun refresh() = Unit
                    // endregion
                """,
            )
        }

        @Test
        fun `gives one finding for each interface, on its first override, and names all its functions`() {
            val code = """
                $contracts
                class A : Screen.Actions, Screen.SuspendActions {
                    override fun onOpen() = Unit
                    override suspend fun refresh() = Unit
                    override fun onClose() = Unit
                    override fun onSearch(query: String) = Unit
                    fun start() = Unit
                    internal fun sync() = Unit
                }
            """

            assertThat(messages(code)).containsExactly(
                "`onOpen()`, `onClose()` and `onSearch()` implement `Screen.Actions` in `A` outside a region of that interface. " +
                    "$MISSING_WHY " +
                    "Fix: move `onOpen()`, `onSearch()` and `onClose()` into a new `// region Screen.Actions`, directly below `start()`.",
                "`refresh()` implements `Screen.SuspendActions` in `A` outside a region of that interface. $MISSING_WHY " +
                    "Fix: move `refresh()` into a new `// region Screen.SuspendActions`, directly below `start()`, " +
                    "after the new region `Screen.Actions`, which also goes there.",
            )
            assertThat(findings(code).map { it.entity.location.source.line }).containsExactly(LINE_OF_BODY, LINE_OF_BODY + 1)
        }

        @Test
        fun `only asks for the markers when the functions already stand together in their place`() {
            assertFixes(
                "class A : Screen.SuspendActions, Closing",
                """
                    // region Screen.SuspendActions
                    override suspend fun refresh() = Unit
                    // endregion
                    override fun onClose() = close()
                    private fun close() = Unit
                """,
                "put `// region Closing` above `onClose()` and `// endregion` below it",
            )
            assertFixes(
                "open class A : Screen.Actions",
                """
                    override fun onOpen() = open()
                    private fun open() = Unit
                    override fun onSearch(query: String) = Unit
                    override fun onClose() = Unit
                """,
                "put `// region Screen.Actions` above `onOpen()` and `// endregion` below `onClose()`",
            )
        }

        @Test
        fun `names a place next to the regions of the other interfaces`() {
            val header = "abstract class A : Screen.SuspendActions, Closing"
            assertFixes(
                header,
                """
                    override fun onClose() = Unit
                    fun start() = Unit
                    // region Screen.SuspendActions
                    override suspend fun refresh() = Unit
                    // endregion
                """,
                "move `onClose()` into a new `// region Closing`, directly below the region `Screen.SuspendActions`",
            )
            assertFixes(
                header,
                """
                    // region Closing
                    override fun onClose() = Unit
                    // endregion
                    override suspend fun refresh() = Unit
                """,
                "move `refresh()` into a new `// region Screen.SuspendActions`, directly above the region `Closing`",
            )
        }

        @Test
        fun `a generic region with functions of the class can't replace the region of an interface`() {
            assertFixes(
                "class A : Closing",
                """
                    // region Work
                    fun start() = Unit
                    override fun onClose() = close()
                    private fun close() = Unit
                    // endregion
                """,
                "move `onClose()` and `close()` into a new `// region Closing`, directly below the region `Work`",
            )
        }

        @Test
        fun `names what has to leave the region it goes next to`() {
            assertFixes(
                "class A : Closing",
                """
                    override fun onClose() = Unit
                    // region Cache
                    private val cache = 1
                    private fun clear() = cache
                    // endregion
                """,
                "move `onClose()` into a new `// region Closing`, directly above the region `Cache`, " +
                    "and move `cache` out of the region `Cache`, to the other side of the new region",
            )
        }

        @Test
        fun `leaves a property where it stands when another one follows below the region`() {
            // The other rule moves the region below `second`. If `first` went along, it would start after `second`.
            assertFixes(
                "class A : Screen.SuspendActions, Closing",
                """
                    // region Closing
                    override fun onClose() = Unit
                    private val first = 1
                    // endregion
                    override suspend fun refresh() = Unit
                    private val second = first
                """,
                "move `refresh()` into a new `// region Screen.SuspendActions`, directly above the region `Closing`",
            )
        }

        @Test
        fun `leaves a property in a feature group when another one follows below the group`() {
            assertFixes(
                "class A : Screen.Actions",
                """
                    // region Screen.Actions
                    // region Search
                    private val first = 1
                    override fun onSearch(query: String) = Unit
                    override fun onClose() = Unit
                    // endregion
                    // endregion
                    override fun onOpen() = Unit
                    private val second = first
                """,
                "move `onOpen()` into the region `Screen.Actions`, directly above the region `Search`",
            )
        }

        @Test
        fun `puts the first region of an enum below its entries`() {
            assertFixes(
                "enum class A : Screen.Actions",
                """
                    ONE;
                    override fun onSearch(query: String) = Unit
                    override fun onOpen() = Unit
                    override fun onClose() = Unit
                """,
                "move `onOpen()`, `onSearch()` and `onClose()` into a new `// region Screen.Actions`, directly below the enum entries",
            )
        }

        @Test
        fun `an ordinary interface with one method needs a region, whatever the names are`() {
            val code = """
                interface UseCase { fun execute() }
                class DeleteUseCase : UseCase { override fun execute() = Unit }
                object Tool : Runnable { override fun run() = Unit }
            """

            assertThat(messages(code).map { it.substringBefore(". Why") }).containsExactly(
                "`execute()` implements `UseCase` in `DeleteUseCase` outside a region of that interface",
                "`run()` implements `Runnable` in `Tool` outside a region of that interface",
            )
        }

        @Test
        fun `needs no region for properties, inherited defaults, delegation and superclass overrides`() {
            assertClean(
                "class A(d: Closing, override val title: String) : Base(), Named, Closing by d",
                """
                    val x = 1
                    override fun onStart() = Unit
                    override fun toString() = ""
                    override fun onCreate() = Unit
                """,
            )
            assertClean(
                "class B : Named",
                """
                // region Named
                override val title = ""
                // endregion
                fun load() = 1
            """,
            )
            assertThat(messages("interface D { fun a() = Unit }\nclass E : D { fun b() = 1 }")).isEmpty()
        }

        @Test
        fun `an overridden delegated function counts`() {
            assertFixes("class A(d: Closing) : Closing by d", "override fun onClose() = Unit", ONE_CLOSE)
        }

        @Test
        fun `a shared function belongs to the first interface, and the second needs no region`() {
            assertClean(
                "abstract class A : Closing, Screen.Actions",
                """
                    // region Closing
                    override fun onClose() = Unit
                    // endregion
                """,
            )
            val wrong = """
                // region Screen.Actions
                override fun onOpen() = Unit
                override fun onClose() = Unit
                // endregion
            """
            assertFixes(
                "abstract class A : Closing, Screen.Actions",
                wrong,
                "move `onClose()` into a new `// region Closing`, directly above the region `Screen.Actions`",
            )
        }

        @Test
        fun `resolves import aliases, type aliases and generics, and overloads by symbol`() {
            val library = "package lib\ninterface Box<T> { interface Sink<T> { fun put(value: T); fun put(value: T, times: Int) } }"
            val code = """
                import lib.Box as B
                typealias Texts = B.Sink<List<kotlin.String>>
                class A : Texts {
                    fun put() = 1
                    // region Box.Sink
                    override fun put(value: List<String>) = Unit
                    override fun put(value: List<String>, times: Int) = Unit
                    // endregion
                }
                class C : Texts {
                    // region Texts
                    override fun put(value: List<String>) = Unit
                    // endregion
                    override fun put(value: List<String>, times: Int) = Unit
                }
            """

            assertThat(fixes(code, library)).containsExactly(
                "write `// region Box.Sink`",
                "move `put(List<String>, Int)` to the end of the region `Texts`",
            )
        }

        @Test
        fun `checks nested classes, objects and companions, and skips interfaces, expect, local and anonymous types`() {
            val code = """
                $contracts
                interface Child : Closing { override fun onClose() = Unit }
                class Outer {
                    val anonymous = object : Closing { override fun onClose() = Unit }
                    fun f() { class Local : Closing { override fun onClose() = Unit } }
                    class Inner : Closing { override fun onClose() = Unit }
                    companion object : Closing { override fun onClose() = Unit }
                }
                enum class E : Closing { ONE { override fun onClose() = Unit }; override fun onClose() = Unit }
            """

            assertThat(messages(code).map { it.substringAfter("in ").substringBefore(" outside") })
                .containsExactly("`Inner`", "the companion object of `Outer`", "`E`")
        }

        @Test
        fun `skips expect classes and checks the actual one and what is nested in it`() {
            val code = """
                interface Closing { fun onClose() }
                expect class Store : Closing { override fun onClose(); class Nested : Closing { override fun onClose() } }
                actual class Store : Closing {
                    actual override fun onClose() = Unit
                    actual class Nested : Closing { actual override fun onClose() = Unit }
                }
            """

            assertThat(untyped(code).map { it.entity.location.source.line }).containsExactly(4, 5)
        }
    }

    @Nested
    inner class Labels {

        @Test
        fun `a wrong label is one finding, also when the closing marker repeats it`() {
            val message = "The region `Search` holds the implementation of `Closing` in `A`, but its name does not say so."
            val code = """
                $contracts
                class A : Closing {
                // region Search
                override fun onClose() = Unit
                // endregion Search
                }
            """

            assertThat(messages(code)).singleElement().asString().startsWith(message)
                .endsWith("Fix: write `// region Closing` and `// endregion Closing`.")
        }

        @Test
        fun `says where the region goes when the new label puts it in another section`() {
            assertFixes(
                "class A : Closing",
                """
                    // region Search
                    override fun onClose() = Unit
                    // endregion
                    fun load() = 1
                """,
                "write `// region Closing`, and move the region directly below `load()`",
            )
        }

        @Test
        fun `two regions with swapped labels are two findings`() {
            val body = """
                // region Closing
                override suspend fun refresh() = Unit
                // endregion
                // region Screen.SuspendActions
                override fun onClose() = Unit
                // endregion
            """

            assertThat(
                fixes(
                    """
                $contracts
                class A : Screen.SuspendActions, Closing {
                $body
                }
            """,
                ),
            )
                .containsExactly("write `// region Screen.SuspendActions`", "write `// region Closing`")
        }

        @Test
        fun `an ambiguous label asks for the full name, which is accepted`() {
            val one = "package one\ninterface Listener { fun onOne() }"
            val two = "package two\ninterface Listener { fun onTwo() }"
            fun code(first: String, second: String) = """
                class A : one.Listener, two.Listener {
                    // region $first
                    override fun onOne() = Unit
                    // endregion
                    // region $second
                    override fun onTwo() = Unit
                    // endregion
                }
            """

            assertThat(messages(code("one.Listener", "two.Listener"), one, two)).isEmpty()
            assertThat(messages(code("Listener", "two.Listener"), one, two)).singleElement().asString()
                .startsWith("The region `Listener` in `A` fits `one.Listener` and `two.Listener`.")
                .endsWith("Fix: write `// region one.Listener`.")
            assertThat(fixes(code("Listener", "Listener"), one, two))
                .containsExactly("write `// region one.Listener`", "write `// region two.Listener`")
            val signatures = findings(code("Listener", "Listener"), one, two).map { it.entity.signature }
            assertThat(signatures).doesNotHaveDuplicates()
        }

        @Test
        fun `a full name is accepted without a collision too`() {
            val library = "package lib\ninterface Closing { fun onClose() }"
            val code = """
                class A : lib.Closing {
                // region lib.Closing
                override fun onClose() = Unit
                // endregion
                }
            """

            assertThat(messages(code, library)).isEmpty()
        }

        @Test
        fun `a region with the name of an interface and only own functions has the wrong name`() {
            val code = """
                $contracts
                abstract class A : Closing {
                // region Closing
                fun start() = 1
                // endregion
                }
            """

            assertThat(messages(code)).singleElement().asString()
                .startsWith("The region `Closing` in `A` holds none of the functions of that interface.")
                .endsWith("Fix: name the region after what its functions do.")
        }
    }

    @Nested
    inner class Ownership {

        @Test
        fun `reports an override outside its region, with its place in the order of the interface`() {
            assertFixes(
                "class A : Screen.Actions",
                """
                    override fun onSearch(query: String) = Unit
                    // region Screen.Actions
                    override fun onOpen() = open()
                    private fun open() = Unit
                    override fun onClose() = Unit
                    // endregion
                """,
                "move `onSearch()` into the region `Screen.Actions`, directly below `open()`",
            )
        }

        @Test
        fun `reports an override in the region of another interface, with its helper`() {
            val body = """
                // region Screen.SuspendActions
                override suspend fun refresh() = Unit
                override fun onClose() = close()
                private fun close() = Unit
                // endregion
                // region Screen.Actions
                override fun onOpen() = Unit
                // endregion
            """
            assertFixes(
                "abstract class A : Screen.SuspendActions, Screen.Actions",
                body,
                "move `onClose()` and `close()` to the end of the region `Screen.Actions`",
            )
        }

        @Test
        fun `reports functions that the interface does not declare, and allows private helpers`() {
            val body = """
                fun load() = 1
                // region Closing
                override fun onClose() = close()
                private fun close() = Unit
                fun start() = 1
                internal fun sync() = 1
                override fun onStart() = Unit
                // endregion
                private fun help() = 1
            """

            assertThat(
                fixes(
                    """
                $contracts
                class A : Base(), Closing {
                $body
                }
            """,
                ),
            ).containsExactly(
                "move `start()` out of the region `Closing`, directly below `load()`",
                "move `sync()` out of the region `Closing`, directly below the region `Closing`",
                "move `onStart()` out of the region `Closing`, directly below `load()`, after `start()`, which also goes there",
            )
        }

        @Test
        fun `sends a function that leaves to its overloads`() {
            assertFixes(
                "class A : Closing",
                """
                    fun load() = 1
                    fun save() = 1
                    // region Closing
                    override fun onClose() = Unit
                    fun load(page: Int) = page
                    // endregion
                """,
                "move `load(Int)` out of the region `Closing`, directly below `load()`",
            )
        }

        @Test
        fun `reports a second region of an interface once`() {
            assertFixes(
                "abstract class A : Screen.Actions",
                """
                    // region Screen.Actions
                    override fun onSearch(query: String) = Unit
                    // endregion
                    // region Screen.Actions
                    override fun onClose() = close()
                    private fun close() = Unit
                    // endregion
                """,
                "move `onClose()` and `close()` to the end of the region `Screen.Actions` that starts with `onSearch()`, " +
                    "and delete the region `Screen.Actions` that starts with `onClose()`, which is then empty",
            )
            assertFixes(
                "abstract class A : Screen.Actions",
                """
                    // region Screen.Actions
                    override fun onSearch(query: String) = Unit
                    // endregion
                    // region Screen.Actions
                    override fun onOpen() = Unit
                    // endregion
                """,
                "move `onOpen()` into the region `Screen.Actions` that starts with `onSearch()`, directly above `onSearch()`, " +
                    "and delete the region `Screen.Actions` that starts with `onOpen()`, which is then empty",
            )
        }

        @Test
        fun `a feature region beside the region of its interface goes into it`() {
            assertFixes(
                "abstract class A : Screen.Actions",
                """
                    // region Screen.Actions
                    override fun onOpen() = Unit
                    // endregion
                    // region Search
                    override fun onSearch(query: String) = Unit
                    // endregion
                """,
                "move the region `Search` to the end of the region `Screen.Actions`",
            )
        }

        @Test
        fun `reports the functions that break the order of the interface`() {
            assertFixes(
                "class A : Screen.Actions",
                """
                    // region Screen.Actions
                    override fun onOpen() = Unit
                    override fun onClose() = close()
                    private fun close() = Unit
                    override fun onSearch(query: String) = Unit
                    // endregion
                """,
                "move `onClose()` and `close()` directly below `onSearch()`",
            )
        }

        @Test
        fun `moves as few functions as possible into the order of the interface`() {
            assertThat(
                fixes(
                    """
                        interface Api { fun a(); fun b(); fun c(); fun d(); fun e() }
                        class A : Api {
                            // region Api
                            override fun b() = Unit
                            override fun d() = Unit
                            override fun a() = Unit
                            override fun e() = Unit
                            override fun c() = Unit
                            // endregion
                        }
                    """,
                ),
            ).containsExactly("move `a()` directly above `b()`", "move `c()` directly below `b()`")
        }

        @Test
        fun `checks the order of inherited functions, but never one of the parent against one of the child`() {
            fun code(vararg names: String) = """
                interface Parent<T> { fun load(value: T); fun save() }
                interface Child : Parent<Int> { fun own() }
                class A : Child {
                    // region Child
                    ${names.joinToString("\n") {
                if (it == "load") "override fun load(value: Int) = Unit" else "override fun $it() = Unit"
            }}
                    // endregion
                }
            """

            assertThat(fixes(code("save", "load", "own"))).containsExactly("move `save()` directly below `load()`")
            assertThat(messages(code("load", "own", "save"))).isEmpty()
            assertThat(messages(code("own", "load", "save"))).isEmpty()
        }

        @Test
        fun `a parent orders the functions it declares also when the child repeats one of them`() {
            val code = """
                interface Parent { fun load(); fun save() }
                interface Child : Parent { override fun load() }
                class A : Child {
                    // region Child
                    override fun save() = Unit
                    override fun load() = Unit
                    // endregion
                }
            """

            assertThat(fixes(code)).containsExactly("move `save()` directly below `load()`")
        }

        @Test
        fun `a child that turns two functions of its parent around leaves only their order open`() {
            fun code(vararg names: String) = """
                interface Parent { fun a(); fun b(); fun c(); fun d() }
                interface Child : Parent { override fun c(); override fun a() }
                abstract class A : Child {
                    // region Child
                    ${names.joinToString("\n") { "override fun $it() = Unit" }}
                    // endregion
                }
            """

            assertThat(fixes(code("a", "b", "d", "c"))).containsExactly("move `d()` directly below `c()`")
            assertThat(fixes(code("b", "a", "c", "d"))).containsExactly("move `b()` directly below `a()`")
            assertThat(messages(code("a", "b", "c", "d"))).isEmpty()
            assertThat(messages(code("c", "a", "d"))).isEmpty()
        }

        @Test
        fun `parents that order their functions in a circle keep the order towards the others`() {
            fun code(vararg names: String) = """
                interface P1 { fun a(); fun b(); fun z() }
                interface P2 { fun b(); fun c(); fun z() }
                interface P3 { fun c(); fun a(); fun z() }
                interface Child : P1, P2, P3
                class A : Child {
                    // region Child
                    ${names.joinToString("\n") { "override fun $it() = Unit" }}
                    // endregion
                }
            """

            assertThat(messages(code("b", "a", "c", "z"))).isEmpty()
            assertThat(fixes(code("a", "z", "b", "c"))).containsExactly("move `z()` directly below `c()`")
        }

        @Test
        fun `a group moves without its properties, and its types make room for a function that goes below it`() {
            assertFixes(
                "abstract class A : Screen.Actions",
                """
                    // region Screen.Actions
                    // region Second
                    val cache = 1
                    override fun onSearch(query: String) = Unit
                    // endregion
                    override fun onOpen() = Unit
                    // endregion
                """,
                "move the region `Second` without `cache` directly below `onOpen()`",
            )
            assertFixes(
                "abstract class A : Screen.Actions",
                """
                    // region Screen.Actions
                    override fun onSearch(query: String) = Unit
                    // region First
                    override fun onOpen() = Unit
                    class State
                    // endregion
                    // endregion
                """,
                "move `onSearch()` directly below the region `First`, " +
                    "and move `State` out of the region `First`, to the other side of `onSearch()`",
            )
        }

        @Test
        fun `a renamed region stays, and what stands on the wrong side of its functions leaves it`() {
            assertFixes(
                "class A : Closing",
                """
                    // region Work
                    class State
                    override fun onClose() = Unit
                    val cache = 1
                    // endregion
                """,
                "write `// region Closing`, and move `cache` out of the region, directly above it, " +
                    "and move `State` out of the region, directly below it",
            )
        }

        @Test
        fun `a function that leaves goes next to its overload in another region`() {
            assertFixes(
                "class A : Closing",
                """
                    // region Loading
                    fun load(id: Int) = Unit
                    // endregion
                    fun start() = Unit
                    // region Closing
                    override fun onClose() = Unit
                    fun load(id: String) = Unit
                    // endregion
                """,
                "move `load(String)` out of the region `Closing`, directly below `load(Int)`",
            )
        }

        @Test
        fun `a region that gets functions keeps its helpers, so that no other fix deletes it`() {
            val code = """
                interface One { fun a(); fun b() }
                interface Two { fun c() }
                class A : One, Two {
                    // region One
                    override fun a() = Unit
                    // endregion
                    override fun c() = Unit
                    // region Two
                    // region Work
                    // region One
                    override fun b() = Unit
                    // endregion
                    private fun help() = Unit
                    // endregion
                    // endregion
                }
            """

            assertThat(fixes(code)).containsExactly(
                "move `c()` into the region `Two`, directly above the region `Work`",
                "move `b()` to the end of the region `One` that starts with `a()`, " +
                    "and delete the region `One` that starts with `b()`, which is then empty",
            )
        }

        @Test
        fun `a region with the name of an interface misleads also inside another region`() {
            assertFixes(
                "class A : Closing",
                """
                    // region Work
                    // region Closing
                    fun load() = Unit
                    // endregion
                    // endregion
                    // region Closing
                    override fun onClose() = Unit
                    // endregion
                """,
                "name the region after what its functions do",
            )
        }

        @Test
        fun `no fix goes next to a region that another fix empties`() {
            val code = """
                interface One { fun a() }
                interface Two { fun b() }
                class A : One, Two {
                    // region Two
                    override fun b() = Unit
                    internal fun sync() = Unit
                    fun load() = Unit
                    // endregion
                    // region One
                    override fun a() = Unit
                    // endregion
                    // region Cache
                    val cache = 1
                    class State
                    // endregion
                }
            """

            assertThat(fixes(code)).noneMatch { "delete the region `Cache`" in it }
                .contains(
                    "move `load()` out of the region `Two`, directly below the region `Cache`, " +
                        "and move `State` out of the region `Cache`, to the other side of `load()` and `sync()`",
                )
        }

        @Test
        fun `a feature group stands at the place of its first function`() {
            val header = "class A : Screen.Actions"
            assertFixes(
                header,
                """
                    // region Screen.Actions
                    override fun onClose() = Unit
                    // region Opening
                    override fun onOpen() = Unit
                    override fun onSearch(query: String) = Unit
                    // endregion
                    // endregion
                """,
                "move `onClose()` directly below the region `Opening`",
            )
            assertFixes(
                "abstract $header",
                """
                    // region Screen.Actions
                    // region Close
                    override fun onClose() = Unit
                    // endregion
                    override fun onOpen() = Unit
                    // endregion
                """,
                "move the region `Close` directly below `onOpen()`",
            )
            assertClean(
                header,
                """
                    // region Screen.Actions
                    // region Edges
                    override fun onOpen() = Unit
                    override fun onClose() = Unit
                    // endregion
                    override fun onSearch(query: String) = Unit
                    // endregion
                """,
            )
        }

        @Test
        fun `a feature region beside the region goes to its place in the order`() {
            assertFixes(
                "abstract class A : Screen.Actions",
                """
                    // region Screen.Actions
                    override fun onClose() = Unit
                    // endregion
                    // region Opening
                    override fun onOpen() = Unit
                    // endregion
                """,
                "move the region `Opening` into the region `Screen.Actions`, directly above `onClose()`",
            )
        }

        @Test
        fun `a feature region goes into a region that holds only private helpers so far, and that region to its own place`() {
            assertFixes(
                "abstract class A : Screen.Actions",
                """
                    // region Opening
                    override fun onOpen() = Unit
                    // endregion
                    private fun load() = Unit
                    // region Screen.Actions
                    private fun help() = Unit
                    // endregion
                """,
                "move the region `Opening` into the region `Screen.Actions`, directly above `help()`, " +
                    "and move that region directly above `load()`",
            )
        }

        @Test
        fun `what initializes the class leaves a group of helpers that gets a function above it`() {
            fun fix(member: String) = fixes(
                """
                    interface Actions { fun run() }
                    class A : Actions {
                        // region Actions
                        // region Cache
                        $member
                        private fun read() = Unit
                        // endregion
                        // endregion
                        override fun run() = Unit
                    }
                """,
            )
            fun expected(shown: String) = "move `run()` into the region `Actions`, directly above the region `Cache`, " +
                "and move $shown out of the region `Cache`, to the other side of `run()`"

            assertThat(fix("val cache = 0")).containsExactly(expected("`cache`"))
            assertThat(fix("val cache by lazy { 0 }")).containsExactly(expected("`cache`"))
            assertThat(fix("init { println() }")).containsExactly(expected("the final `init` block"))
        }

        @Test
        fun `goes below the last function when a type ends the region`() {
            assertFixes(
                "abstract class A : Screen.Actions",
                """
                    // region Screen.Actions
                    override fun onOpen() = Unit
                    class State
                    // endregion
                    override fun onClose() = Unit
                """,
                "move `onClose()` into the region `Screen.Actions`, directly below `onOpen()`",
            )
        }

        @Test
        fun `the fix for a second region takes only the functions of that interface`() {
            val body = """
                // region Screen.Actions
                override fun onOpen() = Unit
                // endregion
                // region Screen.Actions
                override fun onSearch(query: String) = Unit
                override suspend fun refresh() = load()
                private fun load() = Unit
                // endregion
                // region Screen.SuspendActions
                private fun help() = Unit
                // endregion
            """

            val code = """
                $contracts
                abstract class A : Screen.Actions, Screen.SuspendActions {
                    $body
                }
            """

            assertThat(fixes(code)).containsExactly(
                "move `onSearch()` to the end of the region `Screen.Actions` that starts with `onOpen()`, " +
                    "and delete the region `Screen.Actions` that starts with `onSearch()` once it is empty",
                "move `refresh()` and `load()` into the region `Screen.SuspendActions`, directly above `help()`, " +
                    "and delete the region `Screen.Actions` that starts with `onSearch()` once it is empty",
            )
        }

        @Test
        fun `does not judge the order of an interface without its source, or of a parent against its child`() {
            val code = """
                interface P { fun p() }
                interface C : P { fun c() }
                class A : C, ListIterator<Int> {
                    // region C
                    override fun p() = Unit
                    override fun c() = Unit
                    // endregion
                    // region ListIterator
                    override fun previousIndex() = 0
                    override fun nextIndex() = 0
                    override fun previous() = 0
                    override fun hasPrevious() = false
                    override fun next() = 0
                    override fun hasNext() = false
                    // endregion
                }
            """

            assertThat(messages(code)).isEmpty()
        }
    }

    /** Several findings of one report, which have to fit together. */
    @Nested
    inner class OneReport {

        private fun code(vararg body: String) = """
            interface A { fun a() }
            interface B { fun b() }
            class C : A, B {
            ${body.joinToString("\n")}
            }
        """

        @Test
        fun `two missing regions go to the same place in the order of the header`() {
            assertThat(fixes(code("override fun b() = Unit", "override fun a() = Unit"))).containsExactlyInAnyOrder(
                "move `a()` into a new `// region A`, to the top of the class",
                "move `b()` into a new `// region B`, to the top of the class, after the new region `A`, which also goes there",
            )
        }

        @Test
        fun `both keep their place when they stand in the order of the header`() {
            assertThat(fixes(code("override fun a() = Unit", "override fun b() = Unit"))).containsExactly(
                "put `// region A` above `a()` and `// endregion` below it",
                "put `// region B` above `b()` and `// endregion` below it",
            )
        }

        @Test
        fun `each of the fixes that empty a region together says to delete it`() {
            val code = code("// region Work", "override fun b() = Unit", "override fun a() = Unit", "// endregion")

            assertThat(fixes(code)).hasSize(2).allMatch { it.endsWith(", and delete the region `Work` once it is empty") }
        }
    }

    @Nested
    inner class Structure {

        @Test
        fun `reports the region that breaks the order of the header`() {
            assertFixes(
                "abstract class A : Screen.Actions, Screen.SuspendActions, Closing",
                """
                    // region Screen.SuspendActions
                    override suspend fun refresh() = Unit
                    // endregion
                    // region Screen.Actions
                    override fun onOpen() = Unit
                    // endregion
                """,
                "move the region `Screen.SuspendActions` directly below the region `Screen.Actions`",
            )
        }

        @Test
        fun `an interface region inside a feature region moves out`() {
            assertFixes(
                "class A : Closing",
                """
                    // region Work
                    fun load() = 1
                    // region Closing
                    override fun onClose() = Unit
                    // endregion
                    // endregion
                    private fun help() = 1
                """,
                "move the region `Closing` out of the region `Work`, directly below the region `Work`",
            )
            assertFixes(
                "class A : Closing",
                """
                    // region Work
                    // region Closing
                    override fun onClose() = Unit
                    // endregion
                    // endregion
                    fun load() = 1
                """,
                "move the region `Closing` out of the region `Work`, directly below `load()`, " +
                    "and delete the region `Work`, which is then empty",
            )
        }

        @Test
        fun `allows one level of feature groups inside an interface region`() {
            val header = "abstract class A : Screen.Actions"
            assertClean(
                header,
                """
                    // region Screen.Actions
                    // region Open
                    override fun onOpen() = Unit
                    // endregion
                    // region Close
                    override fun onClose() = Unit
                    // endregion
                    // endregion
                """,
            )
            assertFixes(
                header,
                """
                    // region Screen.Actions
                    // region Open
                    override fun onOpen() = Unit
                    // region Search
                    override fun onSearch(query: String) = Unit
                    // endregion
                    // endregion
                    // endregion
                """,
                "delete the markers of the region `Search`",
            )
        }

        @Test
        fun `an interface region inside one with the same name loses its markers`() {
            assertFixes(
                "abstract class A : Closing",
                """
                    // region Closing
                    // region Closing
                    override fun onClose() = Unit
                    // endregion
                    // endregion
                """,
                "delete the markers of the inner one",
            )
        }

        @Test
        fun `says which of two nested regions with one name and one first function it means`() {
            assertFixes(
                "abstract class A : Screen.Actions",
                """
                    // region Screen.Actions
                    // region Screen.Actions
                    private fun log() = Unit
                    // endregion
                    override fun onOpen() = Unit
                    // endregion
                    override fun onSearch(query: String) = Unit
                """,
                "move `onSearch()` to the end of the outer region `Screen.Actions`",
            )
        }

        @Test
        fun `a group in the region of an interface can't have the name of another interface`() {
            fun fixesFor(outer: String, inner: String) = fixes(
                """
                    interface One { fun a() }
                    interface Two { fun b() }
                    class A : One, Two {
                        // region $outer
                        // region $inner
                        override fun a() = Unit
                        // endregion
                        // endregion

                        // region Two
                        override fun b() = Unit
                        // endregion
                    }
                """,
            )

            assertThat(fixesFor(outer = "One", inner = "Two")).containsExactly("name the region after what its functions do")
            assertThat(fixesFor(outer = "Feature", inner = "Two"))
                .containsExactly("write `// region One`", "name the region after what its functions do")
            assertThat(fixesFor(outer = "One", inner = "Search")).isEmpty()
            assertThat(fixesFor(outer = "One", inner = "Two functions")).isEmpty()
        }

        @Test
        fun `a group inside a group only loses its markers, whatever its name is`() {
            assertThat(
                fixes(
                    """
                        interface One { fun a() }
                        interface Two { fun b() }
                        class A : One, Two {
                            // region One
                            // region Search
                            // region Two
                            override fun a() = Unit
                            // endregion
                            // endregion
                            // endregion

                            // region Two
                            override fun b() = Unit
                            // endregion
                        }
                    """,
                ),
            ).hasSize(1).allMatch { it.startsWith("delete the markers of the ") }
        }

        @Test
        fun `reports the order apart from the markers of an inner region`() {
            val code = """
                $contracts
                abstract class A : Screen.Actions {
                    // region Screen.Actions
                    override fun onClose() = Unit
                    // region Screen.Actions
                    override fun onOpen() = Unit
                    // endregion
                    // endregion
                }
            """

            assertThat(
                fixes(code),
            ).containsExactlyInAnyOrder("move `onClose()` directly below `onOpen()`", "delete the markers of the inner one")
        }

        @Test
        fun `leaves malformed markers and the functions around them to the other rule`() {
            val bodies = listOf(
                "// region Closing\noverride fun onClose() = Unit",
                "override fun onClose() = Unit\n// endregion",
                """
                    // region
                    override fun onClose() = Unit
                    // endregion
                """,
                """
                    // region Closing
                    // endregion
                    override fun onClose() = Unit
                """,
                """
                    // region Closing
                    override fun onClose() = Unit
                    // endregion Other
                """,
            )

            bodies.forEach {
                assertThat(
                    messages(
                        """
                $contracts
                class A : Closing {
                $it
                }
            """,
                    ),
                ).describedAs(it).isEmpty()
            }
        }
    }

    @Nested
    inner class UseCases {

        private val import = "import com.example.core.usecase.UseCase\n$contracts"

        @Test
        fun `a single use case interface needs no region, with or without helpers and a superclass`() {
            val code = """
                $import
                class A : UseCase<Int, Int> { override suspend fun execute(args: Int) = args }
                class B : Base(), UseCase<Int, Int> {
                    // region Work
                    override suspend fun execute(args: Int) = help()
                    private fun help() = 1
                    // endregion
                    data class Args(val id: Int)
                }
            """

            assertThat(messages(code, useCase)).isEmpty()
        }

        @Test
        fun `a second interface brings the general rule back`() {
            val code = """
                $import
                class A : UseCase<Int, Int>, Closing {
                    override suspend fun execute(args: Int) = args
                    override fun onClose() = Unit
                }
            """

            assertThat(messages(code, useCase)).hasSize(2)
        }

        @Test
        fun `a voluntary region is checked as usual`() {
            fun code(extra: String) = """
                $import
                class A : UseCase<Int, Int> {
                    // region UseCase
                    override suspend fun execute(args: Int) = args
                    $extra
                    // endregion
                }
            """

            assertThat(messages(code("private fun help() = 1"), useCase)).isEmpty()
            assertThat(fixes(code("fun other() = 1"), useCase))
                .containsExactly("move `other()` out of the region `UseCase`, directly above the region `UseCase`")
        }

        @Test
        fun `a region with the name of the contract and without execute is misleading`() {
            val code = """
                $import
                class A : UseCase<Int, Int> {
                    override suspend fun execute(args: Int) = args
                    // region UseCase
                    fun cancel() = Unit
                    // endregion
                }
            """

            assertThat(messages(code, useCase)).hasSize(2)
                .anyMatch { it.startsWith("The region `UseCase` in `A` holds none of the functions of that interface.") }
                .anyMatch { it.startsWith("`execute()` implements `UseCase` in `A` outside a region of that interface.") }
        }

        @Test
        fun `an unresolved supertype that may be a superclass keeps the exception open`() {
            val code = """
                package com.example.core.usecase
                import lib.Base
                interface UseCase { fun execute() }
                class A : UseCase, Base {
                    constructor() : super()
                    override fun execute() = Unit
                }
            """

            assertThat(untyped(code)).isEmpty()
        }
    }

    @Nested
    inner class PartialTypes {

        @Test
        fun `skips an override that an unresolved type may declare, and checks the rest`() {
            val code = """
                import lib.Remote
                interface Local { fun local(); fun other() }
                class A : Local, Remote {
                    override fun local() = Unit
                    override fun remote() = Unit
                }
                class B : Remote, Local {
                    override fun local() = Unit
                    override fun remote() = Unit
                }
            """

            assertThat(untyped(code)).singleElement().satisfies({
                assertThat(it.message).startsWith("`local()` implements `Local` in `A`")
            })
        }

        @Test
        fun `checks the structure of regions without types`() {
            val code = """
                import lib.*
                class A : One, Two {
                    // region Two
                    override fun two() = Unit
                    // endregion
                    // region One
                    override fun one() = Unit
                    fun own() = 1
                    // endregion
                }
                class B : One {
                    // region Work
                    // region One
                    override fun one() = Unit
                    // endregion
                    // endregion
                }
                class C : One { override fun one() = Unit }
            """

            assertThat(untyped(code).map { it.message.substringAfter("Fix: ") }).containsExactly(
                "move the region `Two` directly below the region `One`.",
                "move `own()` out of the region `One`, directly above the region `One`.",
                "move the region `One` out of the region `Work`, to the top of the class, " +
                    "and delete the region `Work`, which is then empty.",
            )
        }

        @Test
        fun `does not guess from a region that may name an unresolved interface`() {
            val code = """
                import lib.Screen as S
                interface Local { fun local() }
                class A : Local, S {
                    // region Screen
                    override fun remote() = Unit
                    // endregion
                    // region Local
                    override fun local() = Unit
                    // endregion
                }
                class B : one.Listener, two.Listener {
                    // region Listener
                    override fun onOne() = Unit
                    // endregion
                }
            """

            assertThat(untyped(code)).isEmpty()
        }
    }

    @Nested
    inner class Identities {

        @Test
        fun `an unrelated edit, KDoc and annotations change no identity`() {
            val before = """
                $contracts
                abstract class A : Screen.Actions, Closing {
                    override fun onOpen() = Unit
                    override fun onClose() = Unit
                }
            """
            val after = """
                $contracts
                // a comment
                abstract class A : Screen.Actions, Closing {
                    private val state = 1
                    /** Opens it. */
                    @Suppress("unused") // reason
                    override fun onOpen() = println("changed")
                    fun other() = 1
                    override fun onSearch(query: String) = Unit
                    override fun onClose() = Unit
                }
            """

            assertThat(identities(before)).containsExactly("A\$missing region for Screen.Actions").isEqualTo(identities(after))
        }

        @Test
        fun `equal classes in two packages have two identities`() {
            fun code(name: String) = """
                package $name
                interface C { fun c() }
                class A : C { override fun c() = Unit }
            """

            assertThat(identities(code("one")) + identities(code("two"))).doesNotHaveDuplicates().hasSize(2)
        }

        @Test
        fun `two problems in one class have two identities`() {
            val code = """
                $contracts
                class A : Closing {
                    // region Closing
                    override fun onClose() = Unit
                    fun load() = 1
                    fun load(page: Int) = page
                    // endregion
                }
            """

            assertThat(identities(code)).containsExactly("A\$foreign load()", "A\$foreign load(Int)")
        }

        private fun identities(code: String) = findings(code).map { it.entity.signature }
    }

    @Nested
    inner class Switches {

        private val interfaces = """
            interface One { fun onA(); fun onB(); fun onC() }
            interface Two { fun onD(); fun onE() }
            interface Three { fun onF() }
        """

        @Test
        fun `without requireRegions an interface without a region is fine, alone and next to a region`() {
            assertMessages(
                """
                    override fun onC() = Unit
                    fun load() = 1
                    // region Two
                    override fun onD() = Unit
                    override fun onE() = Unit
                    // endregion
                    // region Work
                    override fun onA() = Unit
                    override fun onF() = Unit
                    // endregion
                    private fun help() = 1
                """,
                REQUIRE_REGIONS,
            )
        }

        @Test
        fun `without requireRegions an override outside the region of its interface still goes into it`() {
            assertMessages(
                """
                    override fun onB() = Unit
                    // region One
                    override fun onA() = Unit
                    override fun onC() = Unit
                    // endregion
                    override fun onF() = Unit
                """,
                REQUIRE_REGIONS,
                "`onB()` implements `One` in `A`, but stands outside its region. " +
                    "Why: a reader who opens the region takes it for the whole implementation. " +
                    "Fix: move `onB()` into the region `One`, directly below `onA()`.",
            )
        }

        @Test
        fun `without requireRegions an override leaves the region of another interface for the class body`() {
            assertMessages(
                """
                    fun load() = 1
                    // region Two
                    override fun onA() = Unit
                    override fun onD() = Unit
                    // endregion
                    internal fun sync() = 1
                """,
                REQUIRE_REGIONS,
                "`onA()` implements `One` in `A`, but stands in the region `Two`. " +
                    "Why: a reader takes it for a part of that implementation. " +
                    "Fix: move `onA()` out of the region `Two`, directly above the region `Two`.",
            )
        }

        /** Outside a region, [ClassMemberOrder] wants the helper with the private functions. */
        @Test
        fun `without requireRegions an override that leaves takes its helpers to the private functions`() {
            val fix = "move `onF()` and `help()` out of the region `Two`, directly above `other()`"
            val body = """
                // region Two
                override fun onD() = Unit
                override fun onF() = help()
                private fun help() = Unit
                // endregion
                internal fun sync() = 1
                private fun other() = 1
            """
            assertThat(messages(body, REQUIRE_REGIONS).map { it.substringAfter("Fix: ").removeSuffix(".") }).containsExactly(fix)
            assertClean(
                """
                // region Two
                override fun onD() = Unit
                // endregion
                internal fun sync() = 1
                override fun onF() = help()
                private fun help() = Unit
                private fun other() = 1
                """,
            )
        }

        @Test
        fun `without requireRegions a type in the region makes room for the override and its helpers`() {
            val body = """
                // region Two
                override fun onA() = help()
                private fun help() = Unit
                override fun onF() = other()
                private fun other() = Unit
                override fun onD() = Unit
                class Args
                // endregion
            """
            assertThat(messages(body, REQUIRE_REGIONS).map { it.substringAfter("Fix: ").removeSuffix(".") }).containsExactly(
                "move `onA()` and `help()` out of the region `Two`, directly below the region `Two`, " +
                    "and move `Args` out of the region `Two`, to the other side of `onA()`, `help()`, `onF()` and `other()`",
                "move `onF()` and `other()` out of the region `Two`, directly below the region `Two`, " +
                    "after `onA()` and `help()`, which also go there, " +
                    "and move `Args` out of the region `Two`, to the other side of `onF()` and `other()`",
            )
        }

        @Test
        fun `without requireRegions a region with the name of an interface but none of its functions needs another name`() {
            assertMessages(
                """
                    // region Two
                    override fun onA() = Unit
                    override fun onF() = Unit
                    // endregion
                """,
                REQUIRE_REGIONS,
                "The region `Two` in `A` holds none of the functions of that interface. " +
                    "Why: a reader looks for the implementation of `Two` there. " +
                    "Fix: name the region after what its functions do.",
            )
        }

        @Test
        fun `without requireRegions a feature region may hold a whole implementation, but not under the name of another interface`() {
            assertMessages(
                """
                    // region Work
                    override fun onF() = Unit
                    // endregion
                    // region Two
                    override fun onA() = Unit
                    // endregion
                """,
                REQUIRE_REGIONS,
                "The region `Two` holds the implementation of `One` in `A`, but its name does not say so. $MISSING_WHY " +
                    "Fix: write `// region One`.",
            )
        }

        @Test
        fun `without checkFunctionOrder the functions of a region may have any order, also in a new region and a group`() {
            assertMessages(
                """
                    // region One
                    // region Save
                    override fun onC() = Unit
                    override fun onB() = Unit
                    // endregion
                    override fun onA() = Unit
                    // endregion
                    override fun onE() = Unit
                    override fun onD() = Unit
                """,
                FUNCTION_ORDER,
                "`onE()` and `onD()` implement `Two` in `A` outside a region of that interface. $MISSING_WHY " +
                    "Fix: put `// region Two` above `onE()` and `// endregion` below `onD()`.",
            )
        }

        @Test
        fun `without checkFunctionOrder an override goes to the end of its region`() {
            assertMessages(
                """
                    override fun onA() = Unit
                    // region One
                    override fun onC() = Unit
                    override fun onB() = Unit
                    // endregion
                """,
                FUNCTION_ORDER,
                "`onA()` implements `One` in `A`, but stands outside its region. " +
                    "Why: a reader who opens the region takes it for the whole implementation. " +
                    "Fix: move `onA()` to the end of the region `One`.",
            )
        }

        @Test
        fun `without checkRegionOrder the regions may have any order, and a new one goes below them`() {
            assertMessages(
                """
                    override fun onA() = Unit
                    fun load() = 1
                    // region Three
                    override fun onF() = Unit
                    // endregion
                    // region Two
                    override fun onE() = Unit
                    override fun onD() = Unit
                    // endregion
                """,
                REGION_ORDER,
                "`onA()` implements `One` in `A` outside a region of that interface. $MISSING_WHY " +
                    "Fix: move `onA()` into a new `// region One`, directly below the region `Two`.",
                "`onE()` breaks the order of `Two` in `A`. " +
                    "Why: a reader compares the implementation with the interface from top to bottom. " +
                    "Fix: move `onE()` directly below `onD()`.",
            )
        }

        @Test
        fun `with all switches off the name, the content, a second region and the nesting are still checked`() {
            val body = """
                override fun onF() = Unit
                // region Work
                fun load() = 1
                // region Two
                override fun onE() = Unit
                override fun onD() = Unit
                // endregion
                // endregion
                // region One
                override fun onC() = Unit
                fun save() = 1
                // endregion
                // region One
                override fun onA() = Unit
                // endregion
            """

            assertThat(findings(body, REQUIRE_REGIONS, FUNCTION_ORDER, REGION_ORDER).map { it.entity.signature.substringAfter('$') })
                .containsExactlyInAnyOrder("nested region Two onE()", "foreign save()", "second region One onA()")
        }

        private fun assertMessages(body: String, off: String, vararg expected: String) {
            assertThat(messages(body, off)).containsExactly(*expected)
        }

        private fun assertClean(body: String) {
            assertThat(messages(body, REQUIRE_REGIONS)).isEmpty()
            assertThat(otherFindings(classWith(body))).isEmpty()
        }

        private fun messages(body: String, vararg off: String) = findings(body, *off).map { it.message }

        private fun findings(body: String, vararg off: String): List<Finding> = withTypes(classWith(body)) {
            InterfaceImplementationRegion(TestConfig(*off.map { name -> name to false }.toTypedArray()))
                .visitFile(it, LanguageVersionSettingsImpl.DEFAULT)
        }

        private fun classWith(body: String) = """
            $interfaces
            abstract class A : One, Two, Three {
            ${body.trimIndent()}
            }
        """
    }

    private fun assertClean(header: String, body: String) {
        val code = """
            $contracts
            $header {
            ${body.trimIndent()}
            }
        """
        assertThat(messages(code)).isEmpty()
        assertThat(otherFindings(code)).isEmpty()
    }

    /** One finding with this [fix]. That the fix works is up to [InterfaceRegionFixTest]. */
    private fun assertFixes(header: String, body: String, fix: String) {
        val code = """
            $contracts
            $header {
            ${body.trimIndent()}
            }
        """
        assertThat(fixes(code)).containsExactly(fix)
    }

    private fun fixes(code: String, vararg dependencies: String) =
        messages(code, *dependencies).map { it.substringAfter("Fix: ").removeSuffix(".") }

    private fun messages(code: String, vararg dependencies: String) = findings(code, *dependencies).map { it.message }

    private fun findings(code: String, vararg dependencies: String): List<Finding> =
        withTypes(code, *dependencies) { InterfaceImplementationRegion().visitFile(it, LanguageVersionSettingsImpl.DEFAULT) }

    private fun otherFindings(code: String) =
        withTypes(code) { ClassMemberOrder().visitFile(it, LanguageVersionSettingsImpl.DEFAULT) }.map { it.message }

    private fun untyped(code: String): List<Finding> =
        withoutClasspath(code) { InterfaceImplementationRegion().visitFile(it, LanguageVersionSettingsImpl.DEFAULT) }

    private companion object {
        const val MISSING_WHY = "Why: a reader finds the implementation of an interface by the name of its region."
        const val LINE_OF_BODY = 11
        const val REQUIRE_REGIONS = "requireRegions"
        const val FUNCTION_ORDER = "checkFunctionOrder"
        const val REGION_ORDER = "checkRegionOrder"
        const val ONE_CLOSE = "put `// region Closing` above `onClose()` and `// endregion` below it"
    }
}
