package app.futured.lint.detekt.layout

import com.intellij.psi.PsiComment
import org.jetbrains.kotlin.psi.KtDeclaration

/**
 * One malformed marker. [marker] is the comment to change, [neighbor] the declaration next to it.
 * The rule that owns the scope reports it: `ClassMemberOrder` in a class body, `FileDeclarationOrder` in a file.
 */
internal class RegionProblem(
    val kind: Kind,
    val marker: PsiComment,
    private val regionName: String,
    private val closingName: String = "",
    private val neighbor: KtDeclaration? = null,
) {

    /** Stays the same while the marker and its neighbor do, wherever they move. */
    val identity: String
        get() = listOf(kind.name.lowercase(), marker.text.trim(), "at", neighbor?.label ?: "the end").joinToString(" ")

    /**
     * The finding message. [scope] names the class or file, `Search` in backticks for example.
     * [helpersNeedRegion] is whether a private helper may stand next to its operation in a region only.
     */
    fun messageIn(scope: String, helpersNeedRegion: Boolean = true): String = when (kind) {
        Kind.UNNAMED ->
            "This region in $scope has no name. Why: a reader finds a group by its name" +
                (if (helpersNeedRegion) ", and only a named one may keep helpers next to their operation" else "") + ". " +
                "Fix: write `// region <Name>`, or delete this marker and its `// endregion`."

        Kind.EMPTY ->
            "The region `$regionName` in $scope holds no declaration. " +
                "Why: it promises code that is not there. " +
                "Fix: delete both markers, or move them around the declarations they name."

        Kind.UNCLOSED ->
            "The region ${if (regionName.isEmpty()) "without a name" else "`$regionName`"} in $scope is never closed. " +
                "Why: nobody can tell where the group ends, and the IDE does not fold it. " +
                "Fix: add `// endregion` below its last declaration, in the same class body or file, " +
                "or reword this comment when it is no marker."

        Kind.ORPHANED ->
            "This `// endregion` in $scope closes no region. " +
                "Why: nobody can tell where the group starts, and the IDE does not fold it. " +
                "Fix: add `// region <Name>` above the first declaration of the group, in the same class body or file, or delete this marker."

        Kind.MISMATCHED ->
            "The region `$regionName` in $scope is closed as `$closingName`. " +
                "Why: a reader who sees the end of the group gets the wrong name. " +
                "Fix: write `// endregion $regionName`, or `// endregion` without a name."
    }

    enum class Kind { UNNAMED, EMPTY, UNCLOSED, ORPHANED, MISMATCHED }
}
