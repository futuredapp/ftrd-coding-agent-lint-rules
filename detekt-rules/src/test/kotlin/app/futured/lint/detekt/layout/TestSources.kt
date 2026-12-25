package app.futured.lint.detekt.layout

import dev.detekt.test.utils.KotlinAnalysisApiEngine
import dev.detekt.test.utils.compileContentForTest
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType

internal fun parse(code: String): KtFile = compileContentForTest(code.trimIndent())

/** Runs [block] on [code] as detekt's task for a compilation sees it: every type resolves, and the code must compile. */
internal fun <T> withTypes(code: String, vararg dependencies: String, block: (KtFile) -> T): T =
    KotlinAnalysisApiEngine().use { block(it.compile(code.trimIndent(), dependencies.map(String::trimIndent))) }

/** Runs [block] on [code] as the plain `detekt` task sees it: no classpath, so only types from [code] itself resolve. */
internal fun <T> withoutClasspath(code: String, block: (KtFile) -> T): T = KotlinAnalysisApiEngine().use {
    block(it.compile(code.trimIndent(), jvmClasspathRoots = emptyList(), allowCompilationErrors = true))
}

internal fun KtFile.classNamed(name: String): KtClassOrObject =
    collectDescendantsOfType<KtClassOrObject>().single { it.name == name }

internal fun KtClassOrObject.function(name: String): KtNamedFunction =
    declarations.filterIsInstance<KtNamedFunction>().first { it.name == name }
