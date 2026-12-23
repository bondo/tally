package dk.bjarkebjarke.tally.architecture

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// trace: M2-163.2
// trace: M2-163.3
class ScreensHavePreviewsTest {
    @TempDir
    lateinit var dir: File

    private val all = "@Preview(locale = \"da\")\n@PreviewLightDark\n@PreviewFontScale\n"

    private fun violationsOf(code: String): List<String> {
        File(dir, "Screen.kt").writeText("package sample\n\n$code\n")
        return PreviewRules.violations(dir, listOf("Screen.kt"))
    }

    private fun preview(
        annotations: String,
        name: String = "ScreenPreview",
    ) = "$annotations@Composable\nprivate fun $name() {}\n"

    private fun appViolationsOf(
        imports: String,
        body: String,
    ): List<String> {
        File(dir, "Part.kt").writeText("package sample\n\n$imports\n\n@Composable\nfun Part() {\n    $body\n}\n")
        return PreviewRules.appViolations(dir)
    }

    private val text = "import androidx.compose.material3.Text"
    private val column = "import androidx.compose.foundation.layout.Column"
    private val noPreview = "Part.kt: no preview function"

    @Test
    fun everyScreenAndComponentOfTheAppHasPreviews() {
        PreviewRules.appViolations(File("../../app/src/main")).shouldBeEmpty()
    }

    @Test
    fun aCallOfAMaterialOrFoundationComposablePutsAFileInScope() {
        appViolationsOf(text, "Text(\"a\")").shouldContainExactly(noPreview)
        appViolationsOf(column, "Column { }").shouldContainExactly(noPreview)
        appViolationsOf("import androidx.compose.foundation.Canvas", "Canvas (Modifier) {}")
            .shouldContainExactly(noPreview)
        appViolationsOf("import androidx.compose.material3.SnackbarHost", "SnackbarHost(state)")
            .shouldContainExactly(noPreview)
        appViolationsOf("$text as Label", "Label(\"a\")").shouldContainExactly(noPreview)
        appViolationsOf("", "androidx.compose.material3.Text(\"a\")").shouldContainExactly(noPreview)
    }

    @Test
    fun aDefaultsComposableOrACallWithATypeArgumentPutsAFileInScope() {
        appViolationsOf("import androidx.compose.material3.BottomSheetDefaults", "BottomSheetDefaults.DragHandle()")
            .shouldContainExactly(noPreview)
        appViolationsOf("import androidx.compose.foundation.lazy.LazyColumn", "LazyColumn<Int> { }")
            .shouldContainExactly(noPreview)
    }

    @Test
    fun themeStateAndOwnComposablesDoNotPutAFileInScope() {
        appViolationsOf("import androidx.compose.material3.MaterialTheme", "MaterialTheme { OwnScreen() }")
            .shouldBeEmpty()
        appViolationsOf("import androidx.compose.material3.SnackbarHostState", "val s = SnackbarHostState()")
            .shouldBeEmpty()
        appViolationsOf("import androidx.compose.foundation.text.KeyboardOptions", "Own(KeyboardOptions())")
            .shouldBeEmpty()
        appViolationsOf("import sample.Text", "Text(\"a\")").shouldBeEmpty()
    }

    @Test
    fun anImportACommentOrAStringIsNotACall() {
        appViolationsOf(text, "// Text(\"a\")\n    val s = \"Text(1)\"").shouldBeEmpty()
        appViolationsOf(text, "OwnText(1)\n    this.Text(1)").shouldBeEmpty()
    }

    @Test
    fun looksIntoSubdirectoriesAndAtThePreviewsOfAnyFile() {
        File(dir, "sub").mkdir()
        File(dir, "sub/Own.kt").writeText(preview("@PreviewLightDark\n@Preview(locale = \"da\")\n"))
        PreviewRules.appViolations(dir).shouldContainExactly("sub/Own.kt: ScreenPreview has no @PreviewFontScale")
    }

    @Test
    fun failsWhenThereIsNothingToLookAt() {
        PreviewRules.appViolations(File(dir, "gone")).shouldHaveSize(1)
    }

    @Test
    fun acceptsTheThreePreviews() {
        violationsOf(preview(all)).shouldBeEmpty()
        violationsOf(
            preview("@PreviewFontScale\n@Preview(showBackground = true, locale = \"da\")\n@PreviewLightDark\n"),
        ).shouldBeEmpty()
    }

    @Test
    fun reportsAFileWithoutAPreview() {
        violationsOf("@Composable\nfun Screen() {}").shouldContainExactly("Screen.kt: no preview function")
    }

    @Test
    fun reportsAFileThatIsNotThere() {
        PreviewRules.violations(dir, listOf("Gone.kt")).shouldContainExactly("Gone.kt: no such file")
    }

    @Test
    fun reportsEachMissingAnnotation() {
        violationsOf(preview("@PreviewLightDark\n")).shouldContainExactly(
            "Screen.kt: ScreenPreview has no @PreviewFontScale",
            "Screen.kt: ScreenPreview has no @Preview(locale = \"da\")",
        )
        violationsOf(preview("@Preview(locale = \"da\")\n@PreviewFontScale\n"))
            .shouldContainExactly("Screen.kt: ScreenPreview has no @PreviewLightDark")
    }

    @Test
    fun reportsAPreviewInAnotherLanguageOnly() {
        violationsOf(preview("@Preview(locale = \"en\")\n@PreviewLightDark\n@PreviewFontScale\n"))
            .shouldContainExactly("Screen.kt: ScreenPreview has no @Preview(locale = \"da\")")
    }

    @Test
    fun reportsTheSecondPreviewThatLacksOne() {
        violationsOf(preview(all) + preview("@PreviewLightDark\n@Preview(locale = \"da\")\n", "OtherPreview"))
            .shouldContainExactly("Screen.kt: OtherPreview has no @PreviewFontScale")
    }

    @Test
    fun ignoresPreviewsInComments() {
        violationsOf("// @PreviewLightDark fun a() {}\n/* ${all}fun b() {} */")
            .shouldContainExactly("Screen.kt: no preview function")
        violationsOf(preview("@PreviewLightDark\n@PreviewFontScale\n// @Preview(locale = \"da\")\n"))
            .shouldContainExactly("Screen.kt: ScreenPreview has no @Preview(locale = \"da\")")
        violationsOf(
            preview("@Preview(showBackground = true /* , locale = \"da\" */)\n@PreviewLightDark\n@PreviewFontScale\n"),
        ).shouldContainExactly("Screen.kt: ScreenPreview has no @Preview(locale = \"da\")")
    }

    @Test
    fun checksAFunctionWithAnotherMultipreviewToo() {
        listOf("@PreviewScreenSizes\n", "@PreviewDynamicColors\n").forEach { annotation ->
            violationsOf(preview(all) + preview(annotation, "OtherPreview")).shouldHaveSize(3)
        }
    }
}
