package app.futured.lint.detekt

import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import org.jetbrains.kotlin.analysis.api.projectStructure.KaModule
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtClassLikeDeclaration
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNamedFunction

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

    /** The `expect` declaration of [klass] and its `actual` ones, which may be type aliases. */
    fun declarationsOf(klass: KtClass): List<KtClassLikeDeclaration> =
        files.declarations<KtClassLikeDeclaration>().filter { it.getClassId() == klass.getClassId() }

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
