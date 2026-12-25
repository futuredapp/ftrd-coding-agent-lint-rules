package app.futured.lint.detekt

import app.futured.lint.detekt.layout.FunctionBand

/** The parts of [FileDeclarationOrder] that a project can switch off. The order of the types is always on. */
internal class FileChecks(
    val hasFileName: Boolean,
    val hasFunctionOrder: Boolean,
    val hasOverloads: Boolean,
    val hasPreviews: Boolean,
) {
    /** Without an order all functions share one section, so none of them can be out of place because of another one. */
    fun sectionOf(band: FunctionBand): FileSection = when {
        !hasFunctionOrder || band == FunctionBand.PUBLIC -> FileSection.PUBLIC
        band == FunctionBand.INTERNAL_OR_PROTECTED -> FileSection.INTERNAL
        else -> FileSection.PRIVATE
    }
}
