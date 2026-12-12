package app.futured.lint.detekt

import dev.detekt.api.Config
import dev.detekt.api.Configuration
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import dev.detekt.api.config
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtUserType

/**
 * A use case is a class whose direct supertype is one of [useCaseTypes], such as Arkitekt's `UseCase` or `FlowUseCase`.
 * It must be named with one of [nameSuffixes], hold no `var` and have no public function besides its overrides.
 * The supertype is matched by its simple name, so the rule needs no type resolution;
 * a use case that extends a project base class is not checked.
 */
class UseCaseShape(
    config: Config = Config.empty,
) : Rule(config, DESCRIPTION) {

    @Configuration("Simple names of the supertypes that make a class a use case")
    private val useCaseTypes: List<String> by config(listOf("UseCase", "FlowUseCase"))

    @Configuration("Name endings a use case may have")
    private val nameSuffixes: List<String> by config(listOf("UseCase"))

    override fun visitClass(klass: KtClass) {
        super.visitClass(klass)
        if (klass.isInterface() || !klass.extendsUseCase()) return
        val name = klass.name ?: return

        if (nameSuffixes.none { name.endsWith(it) }) {
            report(klass, "$name is a use case, but its name doesn't end with ${nameSuffixes.joinToString(" or ")}. $NAME_FIX")
        }
        (klass.primaryConstructorParameters.filter { it.isMutable } + klass.getProperties().filter { it.isVar })
            .forEach { report(it, "var ${it.name} makes the use case $name stateful. $VAR_FIX") }
        klass.body?.functions.orEmpty()
            .filter { it.isPublicEntryPoint() }
            .forEach { report(it, "${it.name} is a second public entry point of the use case $name. $FUNCTION_FIX") }
    }

    private fun KtClass.extendsUseCase() = superTypeListEntries.any { entry ->
        (entry.typeReference?.typeElement as? KtUserType)?.referencedName in useCaseTypes
    }

    private fun KtNamedFunction.isPublicEntryPoint() =
        listOf(KtTokens.PRIVATE_KEYWORD, KtTokens.PROTECTED_KEYWORD, KtTokens.OVERRIDE_KEYWORD).none { hasModifier(it) }

    private fun report(declaration: KtNamedDeclaration, message: String) {
        report(Finding(Entity.atName(declaration), message))
    }

    companion object {
        const val DESCRIPTION = "A use case has a telling name, no state and one entry point."
        private const val NAME_FIX = "Why: people and agents find use cases by the suffix. Fix: rename the class."
        private const val VAR_FIX = "Why: Koin can share one instance between components, so the state leaks between them. " +
            "Fix: keep the state in a store or a repository, or make it a val."
        private const val FUNCTION_FIX = "Why: callers bypass execute, which carries cancellation and error handling. " +
            "Fix: make it private, or move it to its own use case."
    }
}
