package app.futured.lint.detekt

import app.futured.lint.detekt.layout.UseCaseContracts
import app.futured.lint.detekt.layout.analyzed
import com.intellij.openapi.util.Key
import org.jetbrains.kotlin.analysis.api.KaExperimentalApi
import org.jetbrains.kotlin.analysis.api.projectStructure.KaModule
import org.jetbrains.kotlin.analysis.api.projectStructure.KaSourceModule
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtFile

/**
 * The internal and private declarations that only previews use, directly or through each other, in all files of a compilation.
 * It holds source elements only, because the symbols of an analysis session end with the session.
 */
internal class PreviewHelpers(
    /** Those that every user proves. */
    val certain: Set<KtDeclaration>,
    /** Those where a user, or what a user is, does not resolve, so nobody can tell. */
    val possible: Set<KtDeclaration>,
) {
    /** detekt creates the rule anew for each file, so the project keeps the result and drops it when the run ends. */
    private class Cache {
        private val helpers = mutableMapOf<KaModule, PreviewHelpers>()

        /** One thread searches while the others wait. */
        @Synchronized
        fun get(module: KaModule, search: () -> PreviewHelpers): PreviewHelpers = helpers.getOrPut(module, search)
    }

    companion object {
        private val CACHE = Key.create<Cache>("futured.PreviewHelpers")
        private val NONE = PreviewHelpers(emptySet(), emptySet())

        /** Searches the compilation of [file] once for all its files, and only when a file has something that can be a helper. */
        @OptIn(KaExperimentalApi::class)
        fun of(file: KtFile, useCases: UseCaseContracts): PreviewHelpers {
            if (file.declarations.none { PreviewHelperSearch.canHelp(it) }) return NONE
            val module = analyzed(file) { useSiteModule }
            val files = (module as? KaSourceModule)?.psiRoots.orEmpty().filterIsInstance<KtFile>()
            if (file !in files) return PreviewHelperSearch(listOf(file), useCases, isWhole = false).find()

            val project = file.project
            val cache = synchronized(CACHE) { project.getUserData(CACHE) ?: Cache().also { project.putUserData(CACHE, it) } }
            return cache.get(module) { PreviewHelperSearch(files, useCases).find() }
        }
    }
}
