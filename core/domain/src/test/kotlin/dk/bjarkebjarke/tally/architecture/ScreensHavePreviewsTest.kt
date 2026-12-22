package dk.bjarkebjarke.tally.architecture

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// trace: M2-163.2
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

    @Test
    fun theListedScreensAndComponentsHavePreviews() {
        val files =
            listOf(
                "household/HouseholdScreen.kt",
                "household/HouseholdManage.kt",
                "household/HouseholdNoticeDialog.kt",
                "join/JoinScreen.kt",
                "account/DeleteAccountDialogs.kt",
                "account/ExportDialog.kt",
                "account/YourNameDialog.kt",
                "home/CreateListDialog.kt",
                "secondfactor/SecondFactorScreen.kt",
                "totp/QrCodeImage.kt",
                "connectivity/OfflineBanner.kt",
                "OverhangMark.kt",
            )

        PreviewRules.violations(File("../../app/src/main/kotlin/dk/bjarkebjarke/tally"), files).shouldBeEmpty()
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
