package app.futured.lint.detekt.layout

import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.junit.jupiter.api.Test

class ClassContractsTest {

    private val screen = """
        package lib

        interface ExampleScreen {
            interface Actions { fun onSearch(query: String) }
            interface SuspendActions { suspend fun refresh() }
        }
        interface Parent { fun inherited() }
        interface Child : Parent { fun own() }
        interface Printable { override fun toString(): String }
        abstract class Base : Parent {
            protected open fun onCreate() = Unit
            open fun shared() = Unit
        }
        interface Shared { fun shared() }
    """

    @Test
    fun `names the direct interfaces in header order with their enclosing types and without type arguments`() {
        val code = """
            import lib.ExampleScreen
            import lib.ExampleScreen.Actions as ScreenActions

            typealias Suspending = ExampleScreen.SuspendActions

            class A : lib.Base(), Suspending, ScreenActions, Comparable<A>, () -> Unit {
                override fun inherited() = Unit
                override suspend fun refresh() = Unit
                override fun onSearch(query: String) = Unit
                override fun compareTo(other: A) = 0
                override fun invoke() = Unit
            }
        """

        withTypes(code, screen) { file ->
            val contracts = ClassContracts.of(file.classNamed("A"))

            assertThat(contracts.isComplete).isTrue()
            assertThat(contracts.interfaces.map { it.label })
                .containsExactly("ExampleScreen.SuspendActions", "ExampleScreen.Actions", "Comparable", "Function0")
            assertThat(contracts.interfaces.map { it.qualifiedName })
                .startsWith("lib.ExampleScreen.SuspendActions", "lib.ExampleScreen.Actions")
        }
    }

    @Test
    fun `finds the owner of each override`() {
        val code = """
            import lib.*

            class A : Base(), Child, Shared, Printable {
                override fun own() = Unit
                override fun inherited() = Unit
                override fun shared() = Unit
                override fun onCreate() = Unit
                override fun toString() = ""
                override fun hashCode() = 0
                fun free() = Unit
            }

            class OnlySuper : Base() {
                override fun inherited() = Unit
            }
        """

        withTypes(code, screen) { file ->
            assertThat(file.owners("A")).containsExactlyEntriesOf(
                linkedMapOf(
                    "own" to "Child",
                    "inherited" to "Child",
                    "shared" to "Shared",
                    "onCreate" to "superclass",
                    "toString" to "Printable",
                    "hashCode" to "superclass",
                    "free" to null,
                ),
            )
            assertThat(file.owners("OnlySuper")).containsEntry("inherited", "superclass")
        }
    }

    @Test
    fun `a method of several interfaces belongs to the first one in the header, delegated ones included`() {
        val code = """
            interface One { fun a(); fun a(x: Int) }
            interface Two { fun a(); fun b() }

            class A(two: Two) : Two by two, One {
                override fun a() = Unit
                override fun a(x: Int) = Unit
            }
        """

        withTypes(code) { file ->
            val klass = file.classNamed("A")
            val contracts = ClassContracts.of(klass)
            val owners = klass.declarations.filterIsInstance<KtNamedFunction>().map { contracts.ownerOf(it) }
            assertThat(owners.map { (it as OverrideOwner.Interface).contract.label }).containsExactly("Two", "One")
        }
    }

    @Test
    fun `a superclass override keeps the visibility it inherits`() {
        val code = """
            class A : lib.Base() {
                override fun inherited() = Unit
                override fun onCreate() = Unit
                public override fun shared() = Unit
            }
            class B : lib.Base() {
                override fun inherited() = Unit
                public override fun onCreate() = Unit
            }
        """

        withTypes(code, screen) { file ->
            val a = file.classNamed("A")
            val contracts = ClassContracts.of(a)
            assertThat(contracts.bandOf(a.function("onCreate"))).isEqualTo(FunctionBand.INTERNAL_OR_PROTECTED)
            assertThat(contracts.bandOf(a.function("shared"))).isEqualTo(FunctionBand.PUBLIC)
            val b = file.classNamed("B")
            assertThat(ClassContracts.of(b).bandOf(b.function("onCreate"))).isEqualTo(FunctionBand.PUBLIC)
        }
    }

    @Test
    fun `without a classpath an override of an unresolved type has an unknown owner`() {
        val code = """
            import lib.Actions
            import lib.Base

            interface Local { fun local() }

            class A : Base(), Local, Actions {
                override fun local() = Unit
                override fun onSearch() = Unit
                override fun toString() = ""
            }

            class B : Actions, Local {
                override fun local() = Unit
            }

            class C {
                override fun toString() = ""
            }
        """

        withoutClasspath(code) { file ->
            assertThat(file.owners("A")).containsExactlyEntriesOf(
                linkedMapOf("local" to "Local", "onSearch" to "unknown", "toString" to "unknown"),
            )
            assertThat(file.owners("B")).describedAs("Actions comes first and may declare it too").containsEntry("local", "unknown")
            assertThat(file.owners("C")).containsEntry("toString", "superclass")
            assertThat(ClassContracts.of(file.classNamed("A")).isComplete).isFalse()
        }
    }

    @Test
    fun `an unresolved supertype without a call is an interface, unless only secondary constructors could call it`() {
        val code = """
            import lib.*

            class A : Screen.Actions, Base() { override fun a() = Unit }
            class B : Base { constructor() : super() }
            object C : Listener<String>
        """

        withoutClasspath(code) { file ->
            assertThat(file.interfaceLabels("A")).containsExactly("Screen.Actions")
            assertThat(file.interfaceLabels("B")).isEmpty()
            assertThat(file.interfaceLabels("C")).containsExactly("Listener")
        }
    }

    @Test
    fun `an unresolved supertype of an expect class may be a superclass, that of an expect interface may not`() {
        val code = """
            expect class Store() : Base { class Nested : Other }
            expect object Single : Base
            expect interface Contract : Base
        """

        withoutClasspath(code) { file ->
            assertThat(listOf("Store", "Nested", "Single").flatMap { file.interfaceLabels(it) }).isEmpty()
            assertThat(ClassContracts.of(file.classNamed("Store")).isComplete).isFalse()
            assertThat(file.interfaceLabels("Contract")).containsExactly("Base")
        }
    }

    @Test
    fun `finds the interface a region names, by its label or its full name`() {
        val code = "class A : lib.ExampleScreen.Actions { override fun onSearch(query: String) = Unit }"

        withTypes(code, screen) { file ->
            val contracts = ClassContracts.of(file.classNamed("A"))
            assertThat(contracts.interfaceNamed("ExampleScreen.Actions")).isNotNull()
            assertThat(contracts.interfaceNamed("lib.ExampleScreen.Actions")).isNotNull()
            assertThat(contracts.interfaceNamed("Actions")).isNull()
            assertThat(contracts.interfaceNamed("Search")).isNull()
        }
        withoutClasspath("import lib.ExampleScreen.Actions\nclass A : Actions { override fun onSearch(query: String) = Unit }") { file ->
            val contracts = ClassContracts.of(file.classNamed("A"))
            assertThat(contracts.interfaceNamed("ExampleScreen.Actions")).isNotNull()
            assertThat(contracts.interfaceNamed("ReActions")).isNull()
        }
    }

    @Test
    fun `an override of a generic parent has an owner, and an unrelated overload next to it has none`() {
        val code = """
            interface Parent<T> { fun put(value: T) }
            interface Child : Parent<List<String>> { fun own() }

            class A : Child {
                override fun put(value: List<String>) = Unit
                fun put(value: String) = Unit
                override fun own() = Unit
            }
        """

        withTypes(code) { file ->
            val klass = file.classNamed("A")
            val contracts = ClassContracts.of(klass)
            val owners = klass.declarations.filterIsInstance<KtNamedFunction>().map { contracts.ownerOf(it) }
            assertThat(owners.map { (it as? OverrideOwner.Interface)?.contract?.label }).containsExactly("Child", null, "Child")
        }
    }

    @Test
    fun `resolves a generic alias of a nested interface through an import alias`() {
        val library = "package lib\ninterface Screen { interface Actions<T> { fun onSelect(value: T) } }"
        val code = """
            import lib.Screen as S

            typealias Selecting<T> = S.Actions<List<T>>

            class A : Selecting<String> { override fun onSelect(value: List<String>) = Unit }
        """

        withTypes(code, library) { file ->
            assertThat(file.interfaceLabels("A")).containsExactly("Screen.Actions")
            assertThat(file.owners("A")).containsEntry("onSelect", "Screen.Actions")
        }
    }

    @Test
    fun `an explicit override that a delegated interface shares belongs to the first interface in the header`() {
        val code = """
            interface A { fun close() }
            interface B { fun close() }
            class C(d: A) : A by d, B { override fun close() = Unit }
        """

        withTypes(code) { file -> assertThat(file.owners("C")).containsEntry("close", "A") }
    }

    @Test
    fun `a label that two interfaces share names neither of them, a full name does`() {
        val one = "package one\ninterface Listener { fun onOne() }"
        val two = "package two\ninterface Listener { fun onTwo() }"
        val code = """
            class A : one.Listener, two.Listener {
                override fun onOne() = Unit
                override fun onTwo() = Unit
            }
        """

        withTypes(code, one, two) { file ->
            val contracts = ClassContracts.of(file.classNamed("A"))
            assertThat(contracts.interfaceNamed("Listener")).isNull()
            assertThat(contracts.interfacesNamed("Listener").map { it.qualifiedName }).containsExactly("one.Listener", "two.Listener")
            assertThat(contracts.interfaceNamed("two.Listener")?.qualifiedName).isEqualTo("two.Listener")
        }
    }

    @Test
    fun `a class with only secondary constructors does not tell a superclass from an interface`() {
        val code = """
            class A : lib.Base {
                constructor() : super()
                override fun onCreate() = Unit
            }
        """

        withoutClasspath(code) { file ->
            val contracts = ClassContracts.of(file.classNamed("A"))
            assertThat(contracts.interfaces).isEmpty()
            assertThat(contracts.isComplete).isFalse()
            assertThat(file.owners("A")).containsEntry("onCreate", "unknown")
        }
    }

    private fun KtFile.interfaceLabels(name: String) =
        ClassContracts.of(classNamed(name)).interfaces.map { it.label }

    private fun KtFile.owners(name: String): Map<String, String?> {
        val klass = classNamed(name)
        val contracts = ClassContracts.of(klass)
        return klass.declarations.filterIsInstance<KtNamedFunction>().associate { function ->
            val owner = when (val owner = contracts.ownerOf(function)) {
                is OverrideOwner.Interface -> owner.contract.label
                OverrideOwner.Superclass -> "superclass"
                OverrideOwner.Unknown -> "unknown"
                null -> null
            }
            function.name.orEmpty() to owner
        }
    }
}
