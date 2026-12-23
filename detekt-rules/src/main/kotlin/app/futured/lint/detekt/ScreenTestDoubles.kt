package app.futured.lint.detekt

import org.jetbrains.kotlin.analysis.api.KaSession
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.psi.KtAnnotationEntry
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.psiUtil.parentsWithSelf

/** Tells previews and test doubles from components and entry points: by the resolved annotation, or by a whole word in the name. */
internal class ScreenTestDoubles(
    private val doubleWords: List<String>,
) {

    /** Whether the declaration, or one around it such as `object CheckoutScreenPreviews`, is a preview or a test double. */
    fun KaSession.isTestDouble(declaration: KtNamedDeclaration, contract: ScreenContract): Boolean =
        declaration.parentsWithSelf.filterIsInstance<KtNamedDeclaration>().any {
            hasWord(it.name.orEmpty(), contract) || isPreview(it) || isSampleData(it)
        }

    /** The feature itself may be a preview, as in `PhotoPreviewScreen`, so its own words don't count. */
    fun hasWord(name: String, contract: ScreenContract): Boolean =
        (name.words() - contract.name.words()).any { word -> doubleWords.any { it.equals(word, ignoreCase = true) } }

    /** Annotated with `@Preview` or a multipreview annotation, or fed by a `@PreviewParameter`. */
    private fun KaSession.isPreview(declaration: KtNamedDeclaration): Boolean {
        val parameters = (declaration as? KtNamedFunction)?.valueParameters.orEmpty()
        return declaration.annotationEntries.any { isPreviewAnnotation(annotationIdOf(it)) } ||
            parameters.any { parameter -> parameter.annotationEntries.any { annotationIdOf(it) in PREVIEW_PARAMETERS } }
    }

    /** A class in a `PreviewParameterProvider` holds what a preview shows. */
    private fun KaSession.isSampleData(declaration: KtNamedDeclaration): Boolean =
        declaration is KtClassOrObject && supertypesOf(declaration).any { classIdOf(it) in PREVIEW_PROVIDERS }

    /** A repeated `@Preview` is stored as `Preview.Container`, so the outermost class decides. */
    private fun KaSession.isPreviewAnnotation(id: ClassId?, seen: Set<ClassId> = emptySet()): Boolean {
        if (id == null || id in seen) return false
        return id.outermostClassId in PREVIEWS ||
            findClass(id)?.annotations.orEmpty().any { isPreviewAnnotation(it.classId, seen + id) }
    }

    /** Whether an annotation of the function or its parameters is missing, or one on their classes, which may make a multipreview. */
    fun KaSession.hasUnresolvedAnnotation(function: KtNamedFunction): Boolean =
        (function.annotationEntries + function.valueParameters.flatMap { it.annotationEntries }).any { !isResolved(annotationIdOf(it)) }

    private fun KaSession.isResolved(id: ClassId?, seen: Set<ClassId> = emptySet()): Boolean {
        if (id == null || id in seen) return id != null
        return findClass(id)?.annotations?.all { isResolved(it.classId, seen + id) } ?: false
    }

    private companion object {
        private val PACKAGES = listOf("androidx/compose/ui", "org/jetbrains/compose/ui", "androidx/compose/desktop/ui")
        val PREVIEWS = PACKAGES.map { ClassId.fromString("$it/tooling/preview/Preview") }
        val PREVIEW_PARAMETERS = PACKAGES.map { ClassId.fromString("$it/tooling/preview/PreviewParameter") }
        val PREVIEW_PROVIDERS = PACKAGES.map { ClassId.fromString("$it/tooling/preview/PreviewParameterProvider") }
    }
}

/** The class of the annotation, also behind an import alias, or null when it does not resolve. */
internal fun KaSession.annotationIdOf(annotation: KtAnnotationEntry): ClassId? =
    annotation.typeReference?.type?.expandedSymbol?.classId
