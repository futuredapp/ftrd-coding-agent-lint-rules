package app.futured.lint.detekt

import app.futured.lint.detekt.layout.UseCaseContracts
import app.futured.lint.detekt.layout.withTypes
import dev.detekt.api.Config
import dev.detekt.test.utils.KotlinAnalysisApiEngine
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.kotlin.config.LanguageVersionSettingsImpl
import org.jetbrains.kotlin.psi.KtFile
import org.junit.jupiter.api.Test

/** What counts as a preview helper of [FileDeclarationOrder] when the compilation has several files. */
class PreviewHelpersTest {

    private val annotations = arrayOf(
        "package androidx.compose.runtime\nannotation class Composable",
        """
            package androidx.compose.ui.tooling.preview
            annotation class Preview
            interface PreviewParameterProvider<T> { val values: Sequence<T> }
        """,
    )
    private val imports = """
        import androidx.compose.runtime.Composable
        import androidx.compose.ui.tooling.preview.Preview
        import androidx.compose.ui.tooling.preview.PreviewParameterProvider
    """

    private val reviewCard = """
        @Composable fun ReviewCard() { stars() }
        @Composable internal fun RatingSummary() = Unit
        @Composable private fun stars() = Unit
        @Preview @Composable fun ReviewCardPreview() { ReviewCard(); RatingSummary() }
    """

    @Test
    fun `an internal composable that a screen in another file uses is production code`() {
        val screen = "@Composable fun ProductScreen() { RatingSummary() }"

        assertThat(messages("ReviewCard.kt", reviewCard, screen)).isEmpty()
        val below = """
            @Composable fun ReviewCard() { stars() }
            @Composable private fun stars() = Unit
            @Composable internal fun RatingSummary() = Unit
            @Preview @Composable fun ReviewCardPreview() { ReviewCard(); RatingSummary() }
        """
        assertThat(messages("ReviewCard.kt", below, screen)).containsExactly(
            "`stars()`, a private function, stands above `RatingSummary()`, an internal function: move `stars()` below `RatingSummary()`",
        )
        assertThat(messages("ReviewCard.kt", below, "fun other() = 1")).isEmpty()
        val lower = below.replace("@Preview", "@Preview @Composable fun FirstPreview() = ReviewCard()\n@Preview")
            .replace("@Composable internal fun RatingSummary() = Unit\n", "") + "\n@Composable internal fun RatingSummary() = Unit"
        assertThat(messages("ReviewCard.kt", lower, "fun other() = 1")).isEmpty()
        assertThat(messages("ReviewCard.kt", lower, screen)).isNotEmpty().noneMatch { "preview helper" in it }
    }

    @Test
    fun `equal composables of other screens do not make the last one the main declaration`() {
        val code = """
            private const val ROWS = 3
            private fun rows() = ROWS
            @Composable internal fun GridSkeleton() { rows() }
            @Composable internal fun ListSkeleton() { rows() }
            @Composable internal fun FilterSkeleton() { rows() }
            @Preview @Composable fun GridPreview() = GridSkeleton()
            @Preview @Composable fun ListPreview() = ListSkeleton()
        """
        val screens = "@Composable fun GridScreen() = GridSkeleton()\n@Composable fun ListScreen() = ListSkeleton()"

        assertThat(messages("SearchResultsSkeletons.kt", code, screens)).noneMatch { "the main declaration" in it }
            .containsExactly(
                "`rows()`, a private function, stands above `FilterSkeleton()`, an internal function: " +
                    "move `rows()` below `FilterSkeleton()`",
            )
    }

    @Test
    fun `an object that the previews of two files use is a helper`() {
        val code = """
            @Composable fun Card(x: Int) = row()
            private fun row() = Unit
            @Preview @Composable fun CardPreview() = Card(CardPreviewData.x)
            internal object CardPreviewData { val x = 1 }
        """
        val other = "@Preview @Composable fun ListPreview() { CardPreviewData.x }"

        assertThat(messages("Card.kt", code, other)).isEmpty()
        assertThat(messages("Card.kt", code, other, "fun load() = CardPreviewData.x")).hasSize(1)
        assertThat(messages("Card.kt", code.replace("Card(CardPreviewData.x)", "Card(1)"), other)).isEmpty()
        assertThat(messages("Card.kt", code.replace("Card(CardPreviewData.x)", "Card(1)"))).hasSize(1)
    }

    @Test
    fun `a file without previews can hold helpers of others`() {
        val code = """
            private fun digits() = 1
            internal fun sample() = digits()
            fun load() = 1
        """

        assertThat(messages("Text.kt", code, "@Preview fun APreview() = sample()"))
            .containsExactly(
                "`digits()`, a preview helper, stands above `load()`, a public function: move `digits()` below `load()`",
                "`sample()`, a preview helper, stands above `load()`, a public function: move `sample()` below `load()`",
            )
        assertThat(messages("Text.kt", code, "fun a() = sample()")).hasSize(2).noneMatch { "preview helper" in it }
    }

    @Test
    fun `a helper may have a helper in another file as its user`() {
        val code = """
            fun load() = help()
            private fun help() = 1
            internal fun sample() = 1
        """
        val helper = "internal fun samples() = listOf(sample())"

        assertThat(messages("Text.kt", code, helper, "@Preview fun APreview() = samples()")).isEmpty()
        assertThat(messages("Text.kt", code, helper, "@Preview fun APreview() = samples()\nfun all() = samples()")).hasSize(1)
        assertThat(messages("Text.kt", code, helper)).hasSize(1)
        val provider = "class Names : PreviewParameterProvider<Int> { override val values = sequenceOf(sample()) }"
        assertThat(messages("Text.kt", code, provider)).isEmpty()
    }

    @Test
    fun `only the overload that production code calls is production code`() {
        val code = """
            fun load() = help()
            private fun help() = 1
            internal fun sample(x: Int) = x
            @Preview fun APreview() = sample(1)
        """
        val overload = "internal fun sample(x: String) = x"

        assertThat(messages("Text.kt", code, overload, "fun all() = sample(\"\")")).isEmpty()
        assertThat(messages("Text.kt", code, overload, "fun all() = sample(2)")).hasSize(1)
    }

    @Test
    fun `finds a user behind another name, and skips other things with the same name`() {
        val code = """
            package shop
            import androidx.compose.ui.tooling.preview.Preview
            fun load() = help()
            private fun help() = 1
            internal fun sample() = 1
            @Preview fun APreview() = sample()
        """

        assertThat(messagesOf("Text.kt", code, "package other\nimport shop.sample as example\nfun all() = example()")).hasSize(1)
        assertThat(messagesOf("Text.kt", code, "package other\nfun sample() = 1\nfun all() = sample()")).isEmpty()
        assertThat(messagesOf("Text.kt", code, "package other\nimport shop.sample\nfun all() = 1")).isEmpty()
        assertThat(messagesOf("Text.kt", code, "package other\nimport shop.sample\nval all = ::sample")).hasSize(1)
    }

    @Test
    fun `an import of a member uses its object or class`() {
        fun card(samples: String) = """
            package shop
            import androidx.compose.ui.tooling.preview.Preview
            fun card() = help()
            private fun help() = 1
            $samples
            @Preview fun CardPreview() { Samples::class }
        """
        fun other(member: String, body: String) = """
            package other
            import androidx.compose.ui.tooling.preview.Preview
            import shop.Samples.$member
            $body
        """
        val sample = card("internal object Samples { val x = 1 }")
        val companion = card("internal class Samples { companion object { val x = 1 } }")
        val enum = card("internal enum class Samples { ONE }")

        val uses = listOf(
            Triple(sample, "x", "x"),
            Triple(sample, "x as y", "y"),
            Triple(companion, "Companion.x", "x"),
            Triple(enum, "*", "ONE"),
        )
        uses.forEach { (code, member, name) ->
            assertThat(messagesOf("Card.kt", code, other(member, "fun prod() { $name }"))).describedAs(member).hasSize(1)
                .noneMatch { "preview helper" in it.substringBefore(':') }
            val unused = code.replace("Samples::class", "card()")
            assertThat(messagesOf("Card.kt", unused, other(member, "@Preview fun APreview() { $name }"))).describedAs(member)
                .isEqualTo(messagesOf("Card.kt", code))
        }
    }

    @Test
    fun `a private function with the name of the file can be a helper`() {
        val code = """
            @Composable fun Card() = Unit
            @Preview fun Demo() { card() }
            private fun card() = 1
        """

        assertThat(messages("Card.kt", code)).isEmpty()
    }

    @Test
    fun `the main declaration of another file is a production user, even when only its previews show it`() {
        val code = """
            fun load() = help()
            private fun help() = 1
            internal fun sample() = 1
        """
        val screen = "@Composable internal fun Screen() { sample() }\n@Preview @Composable fun ScreenPreview() = Screen()"

        assertThat(messages("Text.kt", code, screen)).hasSize(1)
    }

    @Test
    fun `is silent when a reference in another file does not resolve`() {
        val code = """
            import androidx.compose.ui.tooling.preview.Preview
            class Row
            fun load() = help()
            private fun help() = 1
            internal fun Row.sample() = 1
            @Preview fun APreview(row: Row) = row.sample()
        """
        fun check(other: String) = KotlinAnalysisApiEngine().use {
            it.compile(code.trimLines(), listOf(other), jvmClasspathRoots = emptyList(), allowCompilationErrors = true).check("Text.kt")
        }

        assertThat(check("fun all() = 1")).isEmpty()
        assertThat(check("fun all() { Column { sample() } }")).isEmpty()
        assertThat(check("class Names : Missing() { val all = Row().sample() }")).isEmpty()
        assertThat(check("fun all() { Row().sample() }")).hasSize(1)
    }

    @Test
    fun `without the other files only a private declaration can be proven`() {
        val code = """
            $imports
            private fun mine() = 1
            private fun detail() = 1
            internal fun sample() = detail()
            private fun used() = 1
            fun load() = used()
            @Preview fun APreview() = mine() + sample() + used()
        """
        val (whole, part) = withTypes(code.trimLines(), *annotations) { file ->
            listOf(true, false).map { isWhole ->
                val found = PreviewHelperSearch(listOf(file), UseCaseContracts.from(Config.empty), isWhole).find()
                listOf(found.certain, found.possible).map { helpers -> helpers.map { it.name } }
            }
        }

        assertThat(whole).containsExactly(listOf("mine", "sample", "detail"), emptyList())
        assertThat(part).containsExactly(listOf("mine"), listOf("sample", "detail"))
    }

    private fun messages(name: String, code: String, vararg others: String): List<String> =
        messagesOf(name, imports + code, *others.map { imports + it }.toTypedArray())

    private fun messagesOf(name: String, code: String, vararg others: String): List<String> =
        withTypes(code.trimLines(), *others.map { it.trimLines() }.toTypedArray(), *annotations) { it.check(name) }

    /** Without the reason and the name of the file: "what is wrong: the fix". */
    private fun KtFile.check(name: String): List<String> {
        virtualFile.rename(null, name)
        return FileDeclarationOrder().visitFile(this, LanguageVersionSettingsImpl.DEFAULT).map { finding ->
            finding.message.replace(Regex(",? in `[^`]*`\\. Why: .*? Fix: "), ": ").substringBefore(", or put it below").removeSuffix(".")
        }
    }

    private fun String.trimLines() = lines().joinToString("\n") { it.trim() }
}
