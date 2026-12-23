package app.futured.lint.detekt

import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import org.jetbrains.kotlin.analysis.api.projectStructure.KaModule
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType

/**
 * Who implements and who takes each contract in one compilation.
 * It holds source elements only, because the types and symbols of an analysis session end with the session.
 */
internal class ScreenCompilation(
    val files: List<KtFile>,
    private val implementations: Map<ClassId, List<KtClassOrObject>>,
    private val composables: Map<ClassId, List<KtNamedFunction>>,
) {

    /** The classes, objects and interfaces with [contract] among all their supertypes. */
    fun implementations(contract: ScreenContract): List<KtClassOrObject> = implementations[contract.id].orEmpty()

    /** The composables with [contract] in their signature. */
    fun composables(contract: ScreenContract): List<KtNamedFunction> = composables[contract.id].orEmpty()

    private val names: Map<String, List<KtNameReferenceExpression>> by lazy {
        files.flatMap { it.collectDescendantsOfType<KtNameReferenceExpression>() }.groupBy { it.getReferencedName() }
    }

    private val importAliases: Map<String, List<String>> by lazy {
        files.flatMap { it.importDirectives }
            .mapNotNull { import -> import.aliasName?.let { import.importedFqName?.shortName()?.asString().orEmpty() to it } }
            .groupBy({ (name, _) -> name }, { (_, alias) -> alias })
    }

    /** Every place that may name [function], also by an import alias. Only its resolved reference tells. */
    fun namesOf(function: KtNamedFunction): List<KtNameReferenceExpression> {
        val name = function.name.orEmpty()
        return (importAliases[name].orEmpty() + name).distinct().flatMap { names[it].orEmpty() }
    }

    /** [klass], or an `expect` class together with its `actual` ones. */
    fun partsOf(klass: KtClass): List<KtClassOrObject> {
        if (!klass.hasModifier(KtTokens.EXPECT_KEYWORD)) return listOf(klass)
        return files.declarations<KtClassOrObject>().filter { it.getClassId() == klass.getClassId() }
    }

    /** detekt creates the rule anew for each file, so the project keeps the result and drops it when the run ends. */
    private class Cache {
        private val compilations = mutableMapOf<Pair<KaModule, List<String>>, ScreenCompilation>()

        /** One thread searches while the others wait, and it uses its own analysis session. */
        @Synchronized
        fun get(module: KaModule, contractSuffixes: List<String>, search: () -> ScreenCompilation): ScreenCompilation =
            compilations.getOrPut(module to contractSuffixes, search)
    }

    companion object {
        private val CACHE = Key.create<Cache>("futured.ScreenNamePairing")

        fun of(project: Project, module: KaModule, contractSuffixes: List<String>, search: () -> ScreenCompilation): ScreenCompilation {
            val cache = synchronized(CACHE) { project.getUserData(CACHE) ?: Cache().also { project.putUserData(CACHE, it) } }
            return cache.get(module, contractSuffixes, search)
        }
    }
}
