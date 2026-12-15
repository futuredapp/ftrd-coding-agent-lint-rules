package app.futured.lint.detekt

/**
 * A snippet with the complexity of every function that is checked, such as `"f 2, go 3"`, in the order of the findings.
 *
 * [ours] is the score of [DecisionComplexMethod].
 * [detekt] is the score of detekt's `CyclomaticComplexMethod`, so the two show where the rules differ.
 */
class CountingCase(
    val title: String,
    val why: String,
    val ours: String,
    val detekt: String,
    code: String,
) {
    val code = code.trimIndent()

    override fun toString() = title
}
