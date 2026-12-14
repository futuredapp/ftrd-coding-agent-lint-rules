package app.futured.lint.detekt

import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import org.jetbrains.kotlin.psi.KtAnnotatedExpression
import org.jetbrains.kotlin.psi.KtAnnotationEntry
import org.jetbrains.kotlin.psi.KtModifierList
import org.jetbrains.kotlin.psi.psiUtil.getStrictParentOfType

/**
 * A `@Suppress` or `@SuppressWarnings` needs a `// reason: …` comment on the line directly above it, at the end of its line,
 * or above the annotations of the same declaration.
 * It covers every tool that reads `@Suppress`: detekt, ktlint, Konsist and the Kotlin compiler.
 * The rule checks that a reason is there, not that it is a good one: review it in the pull request.
 */
class SuppressWithReason(
    config: Config = Config.empty,
) : Rule(config, DESCRIPTION) {

    override fun visitAnnotationEntry(annotationEntry: KtAnnotationEntry) {
        super.visitAnnotationEntry(annotationEntry)
        if (annotationEntry.shortName?.asString() !in SUPPRESS_ANNOTATIONS || annotationEntry.hasReason()) return

        val annotation = annotationEntry.text.removePrefix("@file:").removePrefix("@")
        report(Finding(Entity.from(annotationEntry), "@$annotation has no reason. $FIX"))
    }

    /**
     * The reason may be at the end of the annotation's line, on the line above it,
     * or on the line above the whole block of annotations and modifiers, such as `@Composable` before `@Suppress`.
     */
    private fun KtAnnotationEntry.hasReason(): Boolean {
        val text = containingFile.text
        val lineEnd = text.indexOf('\n', textRange.endOffset).takeIf { it >= 0 } ?: text.length
        val restOfLine = text.substring(textRange.endOffset, lineEnd)
        val annotations = getStrictParentOfType<KtModifierList>() ?: parent as? KtAnnotatedExpression ?: this
        return TRAILING_REASON.containsMatchIn(restOfLine) ||
            listOf(this, annotations).any { REASON_LINE.matches(text.lineAbove(it.textRange.startOffset).trim()) }
    }

    private fun String.lineAbove(offset: Int): String {
        val lineStart = lastIndexOf('\n', offset - 1) + 1
        return if (lineStart == 0) "" else substring(0, lineStart - 1).substringAfterLast('\n')
    }

    companion object {
        const val DESCRIPTION = "A suppression says why the finding is fine."
        private val SUPPRESS_ANNOTATIONS = setOf("Suppress", "SuppressWarnings")
        private val REASON_LINE = Regex("""//\s*reason:\s*\S.*""")
        private val TRAILING_REASON = Regex("""//\s*reason:\s*\S""")
        private const val FIX = "Why: a reviewer can't judge a suppression without a reason, and nobody knows when to remove it. " +
            "Fix: fix the finding and delete the suppression, or write `// reason: …` on the line above it."
    }
}
