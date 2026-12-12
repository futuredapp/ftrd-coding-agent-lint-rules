package app.futured.lint.detekt

import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import org.jetbrains.kotlin.psi.KtAnnotationEntry

/**
 * A `@Suppress` or `@SuppressWarnings` needs a `// reason: …` comment on the line directly above it or at the end of its line.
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

    private fun KtAnnotationEntry.hasReason(): Boolean {
        val text = containingFile.text
        val lineStart = text.lastIndexOf('\n', textRange.startOffset - 1) + 1
        val lineEnd = text.indexOf('\n', textRange.endOffset).takeIf { it >= 0 } ?: text.length
        val restOfLine = text.substring(textRange.endOffset, lineEnd)
        val lineAbove = if (lineStart == 0) "" else text.substring(0, lineStart - 1).substringAfterLast('\n')
        return TRAILING_REASON.containsMatchIn(restOfLine) || REASON_LINE.matches(lineAbove.trim())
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
