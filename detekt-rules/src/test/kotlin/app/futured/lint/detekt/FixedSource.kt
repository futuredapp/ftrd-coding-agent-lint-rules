package app.futured.lint.detekt

/** One line of a class body. Compared by identity, because two markers can have the same text. */
internal class Line(
    var text: String,
)

/** The two lines of a region. */
internal class Markers(
    val start: Line,
    val end: Line,
)

/** A class body that somebody changes line by line as the fixes say. The readers of both layout rules can share one. */
internal class FixedSource(
    private val code: List<String>,
    val kind: String = "class",
    /** With the colon before them. Empty when there are none. */
    val supertypes: String = "",
) {
    val lines = code.map { Line(it) }.toMutableList()

    /** What the fixes of the report have moved so far. */
    val moved = mutableSetOf<Line>()

    /** The regions that the fixes of the report have created. */
    val newRegions = mutableMapOf<String, Markers>()

    val members: List<String> get() = lines.map { it.text }.filterNot { it.startsWith("//") }

    private var featureNames = 0

    /** A new name for a region that gets one after what its functions do. No two are equal, as a reader would choose them. */
    fun nextFeatureName() = "Feature${++featureNames}"

    /** The class as it was before any fix, with only the lines to [keep]. */
    fun copy(keep: (String) -> Boolean = { true }) = FixedSource(code.filter(keep), kind, supertypes)

    /** Before the fixes of the next report. */
    fun startReport() {
        moved.clear()
        newRegions.clear()
    }

    override fun toString() = lines.joinToString("\n") { it.text }
}
