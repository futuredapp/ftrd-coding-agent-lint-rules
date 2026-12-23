package app.futured.lint.detekt.layout

import dev.detekt.api.Config
import dev.detekt.api.valueOrNull

/**
 * The interfaces that make a class a use case with one entry point, by fully qualified name.
 *
 * They come from one place, the key [KEY] of the `futured` rule set, next to the rules and not inside one,
 * so `ClassMemberOrder`, `FileDeclarationOrder` and `InterfaceImplementationRegion` can't disagree. Each calls [from] with its own config.
 *
 * A pattern is a full name, `app.futured.arkitekt.crusecases.UseCase`, or starts with `*.` in place of the project's package,
 * `*.core.usecase.UseCase`. It needs at least one written package, because a simple name alone also fits unrelated types.
 *
 * `UseCaseShape` is older and keeps its own `useCaseTypes` with simple names.
 */
internal class UseCaseContracts(
    patterns: List<String>,
) {
    private val exactNames = patterns.filterNot { it.startsWith(WILDCARD) }.toSet()
    private val nameEndings = patterns.filter { it.startsWith(WILDCARD) }.map { it.removePrefix("*") }

    init {
        patterns.forEach { pattern ->
            require(PATTERN.matches(pattern)) {
                "'$pattern' in futured > $KEY is not valid. Why: it could match an unrelated type by its simple name. " +
                    "Fix: write the full name of the interface, or `*.` and the end of it with at least one package, " +
                    "such as `*.core.usecase.UseCase`."
            }
        }
    }

    fun matches(qualifiedName: String): Boolean = qualifiedName in exactNames || nameEndings.any { qualifiedName.endsWith(it) }

    companion object {
        const val KEY = "useCaseContracts"

        /** The same list as in `config/config.yml`. */
        val DEFAULT = listOf(
            "app.futured.arkitekt.crusecases.UseCase",
            "app.futured.arkitekt.crusecases.FlowUseCase",
            "*.core.usecase.UseCase",
            "*.core.usecase.OutcomeUseCase",
            "*.core.usecase.FlowUseCase",
            "*.core.usecase.OutcomeFlowUseCase",
        )

        private const val WILDCARD = "*."
        private val PATTERN = Regex("""(\*\.)?(\w+\.)+\w+""")

        /** [ruleConfig] is the config of a rule. Its parent is the `futured` rule set. */
        fun from(ruleConfig: Config): UseCaseContracts =
            UseCaseContracts(ruleConfig.parent?.valueOrNull<List<String>>(KEY) ?: DEFAULT)
    }
}
