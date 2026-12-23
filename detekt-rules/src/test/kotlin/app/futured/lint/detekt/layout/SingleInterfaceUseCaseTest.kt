package app.futured.lint.detekt.layout

import dev.detekt.test.TestConfig
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.jetbrains.kotlin.psi.KtFile
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class SingleInterfaceUseCaseTest {

    private val template = """
        package com.example.app.core.usecase

        interface UseCase<A, T> { suspend fun execute(args: A): T }
        interface FlowUseCase<A, T> { fun execute(args: A): T }
    """
    private val arkitekt = """
        package app.futured.arkitekt.crusecases

        interface UseCase<A, T> { suspend fun build(args: A): T }
    """

    @Test
    fun `finds execute and build of a class with one recognized contract, helpers or not`() {
        val code = """
            import com.example.app.core.usecase.FlowUseCase

            open class Base

            class Execute : com.example.app.core.usecase.UseCase<Unit, Unit> {
                private fun helper() = Unit
                override suspend fun execute(args: Unit) = helper()
            }
            class Build : Base(), app.futured.arkitekt.crusecases.UseCase<Unit, Unit> {
                override suspend fun build(args: Unit) = Unit
            }
            class Flow : FlowUseCase<Unit, Unit> {
                override fun execute(args: Unit) = Unit
            }
        """

        withTypes(code, template, arkitekt) { file ->
            assertThat(file.entryPoint("Execute")).isEqualTo("execute")
            assertThat(file.entryPoint("Build")).isEqualTo("build")
            assertThat(file.entryPoint("Flow")).isEqualTo("execute")
        }
    }

    @Test
    fun `a second interface, another contract or only a matching name does not qualify`() {
        val code = """
            interface UseCase<A, T> { suspend fun execute(args: A): T }
            interface Closeable { fun close() }

            class TwoInterfaces : com.example.app.core.usecase.UseCase<Unit, Unit>, Closeable {
                override suspend fun execute(args: Unit) = Unit
                override fun close() = Unit
            }
            class OwnUseCase : UseCase<Unit, Unit> {
                override suspend fun execute(args: Unit) = Unit
            }
            class NamedUseCase {
                fun execute() = Unit
            }
        """

        withTypes(code, template) { file ->
            assertThat(listOf("TwoInterfaces", "OwnUseCase", "NamedUseCase").map { file.entryPoint(it) }).containsOnlyNulls()
        }
    }

    @Test
    fun `only a class or object that implements the contract qualifies, not an interface that extends it`() {
        val code = """
            import com.example.app.core.usecase.UseCase

            interface Refresh : UseCase<Unit, Unit> { override suspend fun execute(args: Unit) = Unit }
            abstract class Abstract : UseCase<Unit, Unit> { override suspend fun execute(args: Unit) = Unit }
            object Single : UseCase<Unit, Unit> { override suspend fun execute(args: Unit) = Unit }
        """

        withTypes(code, template) { file ->
            assertThat(file.entryPoint("Refresh")).isNull()
            assertThat(file.entryPoint("Abstract")).isEqualTo("execute")
            assertThat(file.entryPoint("Single")).isEqualTo("execute")
        }
    }

    @Test
    fun `an unresolved contract does not qualify`() {
        val code = """
            import com.example.app.core.usecase.UseCase

            class A : UseCase<Unit, Unit> { override suspend fun execute(args: Unit) = Unit }
        """

        withoutClasspath(code) { file -> assertThat(file.entryPoint("A")).isNull() }
    }

    @Test
    fun `the default contracts cover Arkitekt and the template in any project package`() {
        val contracts = UseCaseContracts.from(TestConfig())

        val names = listOf("UseCase", "OutcomeUseCase", "FlowUseCase", "OutcomeFlowUseCase")
        assertThat(names.map { "com.example.core.usecase.$it" }).allMatch { contracts.matches(it) }
        assertThat(listOf("UseCase", "FlowUseCase").map { "app.futured.arkitekt.crusecases.$it" }).allMatch { contracts.matches(it) }
        assertThat(listOf("UseCase", "com.example.UseCase", "com.example.hardcore.usecase.UseCase", "com.core.usecase.MyUseCase"))
            .noneMatch { contracts.matches(it) }
    }

    @ParameterizedTest
    @ValueSource(strings = ["UseCase", "*.UseCase", "*UseCase", "com.*.UseCase", "com.example.*", ""])
    fun `rejects a pattern that could match by simple name only`(pattern: String) {
        assertThatThrownBy { UseCaseContracts(listOf(pattern)) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("useCaseContracts")
            .hasMessageContaining("'$pattern'")
    }

    private fun KtFile.entryPoint(name: String): String? =
        SingleInterfaceUseCase.entryPoint(ClassContracts.of(classNamed(name)), UseCaseContracts(UseCaseContracts.DEFAULT))?.name
}
