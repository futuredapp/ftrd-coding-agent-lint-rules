package app.futured.lint.detekt

import dev.detekt.test.TestConfig
import dev.detekt.test.assertj.assertThat
import dev.detekt.test.lint
import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test

class UseCaseShapeTest {

    private val rule = UseCaseShape()

    @Test
    fun `allows a use case and a flow use case of the right shape`() {
        val code = """
            internal class SyncDataUseCase(private val store: Store) : UseCase<Unit, Unit> {
                override suspend fun build(args: Unit) = store.sync()

                private fun helper() = Unit

                protected fun forSubclasses() = Unit
            }

            class ObserveTicketsUseCase : arkitekt.FlowUseCase<Unit, List<String>> {
                override fun build(args: Unit) = flowOf(emptyList())

                companion object {
                    fun create() = ObserveTicketsUseCase()
                }
            }
        """.trimIndent()

        assertThat(rule.lint(code)).isEmpty()
    }

    @Test
    fun `ignores classes that are not use cases`() {
        val code = """
            class Repository(var cache: String) : Store {
                fun load() = Unit
            }

            interface PagingUseCase : UseCase<Int, Unit>
        """.trimIndent()

        assertThat(rule.lint(code)).isEmpty()
    }

    @Test
    fun `reports a name without the suffix, also for an abstract class form`() {
        val code = """
            class LoginCase : UseCase<Unit, Unit>() {
                override suspend fun build(args: Unit) = Unit
            }
        """.trimIndent()

        val findings = rule.lint(code)

        assertThat(findings).hasSize(1)
        assertThat(findings.single()).hasStartSourceLocation(1, 7)
        Assertions.assertThat(findings.single().message).startsWith("LoginCase is a use case, but its name doesn't end with UseCase.")
    }

    @Test
    fun `reports every var, in the constructor and in the body`() {
        val code = """
            class CountdownUseCase(var seconds: Int) : FlowUseCase<Unit, Int> {
                private var lastValue = 0

                override fun build(args: Unit) = flowOf(seconds)
            }
        """.trimIndent()

        val findings = rule.lint(code)

        assertThat(findings).hasSize(2)
        Assertions.assertThat(findings.map { it.message }).allMatch { it.contains("makes the use case CountdownUseCase stateful") }
    }

    @Test
    fun `reports a public or internal function that is not an override`() {
        val code = """
            class GetUserUseCase : UseCase<Unit, String> {
                override suspend fun build(args: Unit) = "user"

                fun refresh() = Unit

                internal fun clear() = Unit
            }
        """.trimIndent()

        val findings = rule.lint(code)

        assertThat(findings).hasSize(2)
        Assertions.assertThat(findings.map { it.message })
            .allMatch { it.contains("second public entry point of the use case GetUserUseCase") }
    }

    @Test
    fun `takes other name suffixes and supertypes from the config`() {
        val config = TestConfig("nameSuffixes" to listOf("UseCase", "Case"), "useCaseTypes" to listOf("BaseUseCase"))
        val code = """
            class LoginCase : BaseUseCase<Unit, Unit>()

            class GetProfileFlowCase : BaseUseCase<Unit, Unit>()

            class LegacyThing : BaseUseCase<Unit, Unit>()

            class NotChecked : UseCase<Unit, Unit>
        """.trimIndent()

        val findings = UseCaseShape(config).lint(code)

        assertThat(findings).hasSize(1)
        Assertions.assertThat(findings.single().message)
            .startsWith("LegacyThing is a use case, but its name doesn't end with UseCase or Case.")
    }

    @Test
    fun `respects Suppress`() {
        val code = """
            @Suppress("UseCaseShape")
            class LoginCase : UseCase<Unit, Unit>
        """.trimIndent()

        assertThat(rule.lint(code)).isEmpty()
    }
}
