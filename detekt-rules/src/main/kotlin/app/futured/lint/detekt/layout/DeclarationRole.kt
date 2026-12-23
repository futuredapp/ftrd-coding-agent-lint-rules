package app.futured.lint.detekt.layout

import org.jetbrains.kotlin.analysis.api.KaSession
import org.jetbrains.kotlin.analysis.api.annotations.KaAnnotation
import org.jetbrains.kotlin.analysis.api.symbols.KaClassSymbol
import org.jetbrains.kotlin.analysis.api.types.KaClassType
import org.jetbrains.kotlin.analysis.api.types.KaErrorType
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.psi.KtAnnotationEntry
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtTypeReference
import org.jetbrains.kotlin.psi.KtUserType

/** What a top-level declaration is for, by its resolved annotations and supertypes, never by its name. */
internal enum class DeclarationRole {
    ORDINARY,

    /** A composable function that is no preview. */
    COMPOSABLE,

    /** A function with `@Preview` or a multipreview annotation, or a `PreviewParameterProvider`. */
    PREVIEW,

    /** An internal or private declaration that only previews use. It takes the references in the file to tell, so [of] never says so. */
    PREVIEW_HELPER,

    /** A type with `@IncludeErrors`. Each project declares that annotation in its own package, so only the class name counts. */
    ERROR_TEMPLATE,

    /** An annotation or a supertype does not resolve, so the declaration may be a preview. */
    UNKNOWN,
    ;

    companion object {
        private const val ERROR_TEMPLATE_ANNOTATION = "IncludeErrors"
        private val COMPOSABLE_ANNOTATION = FqName("androidx.compose.runtime.Composable")
        private val PREVIEW_ANNOTATIONS = setOf(
            "androidx.compose.ui.tooling.preview.Preview",
            "androidx.compose.desktop.ui.tooling.preview.Preview",
            "org.jetbrains.compose.ui.tooling.preview.Preview",
            "androidx.glance.preview.Preview",
            "androidx.wear.tiles.tooling.preview.Preview",
        ).map { FqName(it) }
        private val PREVIEW_PROVIDERS = setOf(
            "androidx.compose.ui.tooling.preview.PreviewParameterProvider",
            "org.jetbrains.compose.ui.tooling.preview.PreviewParameterProvider",
        ).map { FqName(it) }
        private val KOTLIN = Name.identifier("kotlin")

        private val KaAnnotation.entry: KtAnnotationEntry? get() = psi as? KtAnnotationEntry

        fun of(declaration: KtDeclaration): DeclarationRole = when {
            declaration is KtNamedFunction && declaration.annotationEntries.isNotEmpty() ->
                analyzed(declaration) { ofFunction(declaration) }

            declaration is KtClassOrObject && (declaration.annotationEntries + declaration.superTypeListEntries).isNotEmpty() ->
                analyzed(declaration) { ofClass(declaration) }

            else -> ORDINARY
        }

        private fun KaSession.ofFunction(function: KtNamedFunction): DeclarationRole {
            val names = function.symbol.annotations.map { nameOf(it, function.containingKtFile) }
            val previews = function.symbol.annotations.zip(names).map { (annotation, name) -> isPreview(annotation.classId, name) }
            return when {
                true in previews -> PREVIEW
                null in previews -> UNKNOWN
                COMPOSABLE_ANNOTATION in names -> COMPOSABLE
                else -> ORDINARY
            }
        }

        private fun KaSession.ofClass(klass: KtClassOrObject): DeclarationRole {
            val annotations = klass.symbol.annotations.map { annotation ->
                nameOf(annotation, klass.containingKtFile)?.shortName() ?: annotation.entry?.shortName
            }
            if (annotations.any { it?.asString() == ERROR_TEMPLATE_ANNOTATION }) return ERROR_TEMPLATE
            if (klass.superTypeListEntries.isEmpty()) return ORDINARY

            val supertypes = (klass.symbol as? KaClassSymbol)?.defaultType?.allSupertypes.orEmpty().toList()
            val written = klass.superTypeListEntries.mapNotNull { writtenName(it.typeReference, klass.containingKtFile) }
            return when {
                supertypes.any { (it as? KaClassType)?.classId?.asSingleFqName() in PREVIEW_PROVIDERS } -> PREVIEW
                supertypes.none { it is KaErrorType } -> ORDINARY
                written.any { it in PREVIEW_PROVIDERS } -> PREVIEW
                else -> UNKNOWN
            }
        }

        /** The full name. When the class is not on the classpath, as in code that only iOS compiles, the file itself may still have it. */
        private fun nameOf(annotation: KaAnnotation, file: KtFile): FqName? =
            annotation.classId?.asSingleFqName() ?: writtenName(annotation.entry?.typeReference, file)

        /** The name from an explicit import, or the one in the code when that has a qualifier. */
        private fun writtenName(reference: KtTypeReference?, file: KtFile): FqName? {
            val type = reference?.typeElement as? KtUserType
            val name = type?.referencedName ?: return null
            val qualifiers = generateSequence(type.qualifier) { it.qualifier }.mapNotNull { it.referencedName }.toList().asReversed()
            return if (qualifiers.isEmpty()) file.importNamed(Name.identifier(name)) else FqName((qualifiers + name).joinToString("."))
        }

        private fun KtFile.importNamed(name: Name): FqName? = importDirectives.find { it.importedName == name }?.importedFqName

        /** Null when nobody can tell, because the annotation class or one of its own annotations is not on the classpath. */
        private fun KaSession.isPreview(id: ClassId?, name: FqName?, seen: MutableSet<FqName> = mutableSetOf()): Boolean? = when {
            name == null -> null

            name in PREVIEW_ANNOTATIONS -> true

            name == COMPOSABLE_ANNOTATION || name.startsWith(KOTLIN) || !seen.add(name) -> false

            else -> id?.let { findClass(it) }?.annotations?.map { isPreview(it.classId, it.classId?.asSingleFqName(), seen) }
                ?.let { meta -> if (true in meta || null !in meta) true in meta else null }
        }
    }
}
