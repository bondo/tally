package dk.bjarkebjarke.tally.architecture

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// trace: M2-89.1
class NoNoOpActionsDefaultsTest {
    @TempDir
    lateinit var dir: File

    private fun violationsOf(code: String): List<String> {
        val file = File(dir, "ui/Actions.kt")
        file.parentFile.mkdirs()
        file.writeText("package sample\n\n$code\n")
        return ArchitectureRules.noOpActionsDefaultViolations(dir)
    }

    private fun bundle(params: String) = "data class ScreenActions(\n$params\n)"

    private fun composable(params: String) = "@Composable\nfun Screen(\n$params\n) {}"

    @Test
    fun realSourcesHaveNoNoOpActionsDefaults() {
        ArchitectureRules.noOpActionsDefaultViolations(File("../../app/src/main")).shouldBeEmpty()
    }

    @Test
    fun reportsAnEmptyLambdaDefaultInABundle() {
        violationsOf(bundle("    val onBack: () -> Unit = {},")).single().shouldContain("ui/Actions.kt:4:")
    }

    @Test
    fun reportsAOneAndATwoArgumentNoOpDefaultInABundle() {
        violationsOf(
            bundle(
                "    val onPick: (String) -> Unit = { _ -> },\n    val onSet: (String, Boolean) -> Unit = { _, _ -> },",
            ),
        ).shouldHaveSize(2)
    }

    @Test
    fun reportsABundleParameterWithAnyDefaultInAComposable() {
        violationsOf(composable("    actions: ScreenActions = ScreenActions({}, {}),"))
            .single()
            .shouldContain("ui/Actions.kt:5:")
        violationsOf(composable("    actions: ScreenActions = NoScreenActions,")).shouldHaveSize(1)
        violationsOf(composable("    actions: ScreenActions = ScreenActions(),")).shouldHaveSize(1)
    }

    @Test
    fun reportsABundleParameterWithADefaultInABundle() {
        violationsOf(bundle("    val manage: ManageActions = ManageActions(),")).shouldHaveSize(1)
    }

    @Test
    fun reportsANullableBundleParameterWithADefault() {
        violationsOf(composable("    actions: ScreenActions? = null,")).shouldHaveSize(1)
    }

    @Test
    fun reportsABundleParameterAfterAComparisonInAnEarlierDefault() {
        violationsOf("@Composable\nfun S(wide: Boolean = width > 600, actions: ScreenActions = NoActions) {}")
            .shouldHaveSize(1)
    }

    @Test
    fun ignoresANonActionsDataClass() {
        violationsOf("data class Screen(\n    val onBack: () -> Unit = {},\n    val a: Other = Other(),\n)")
            .shouldBeEmpty()
    }

    @Test
    fun ignoresABundleParameterWithNoDefault() {
        violationsOf(composable("    actions: ScreenActions,")).shouldBeEmpty()
        violationsOf(bundle("    val manage: ManageActions,")).shouldBeEmpty()
    }

    @Test
    fun ignoresAParameterWhoseTypeOnlyContainsActions() {
        violationsOf(composable("    list: List<ScreenActions> = emptyList(),\n    f: (ScreenActions) -> Unit = {},"))
            .shouldBeEmpty()
    }

    @Test
    fun ignoresABundleParameterOfANonComposableFunction() {
        violationsOf("fun screen(\n    actions: ScreenActions = NoActions,\n) {}").shouldBeEmpty()
    }

    @Test
    fun ignoresANonNoOpOrNonCallbackDefaultInABundle() {
        violationsOf(
            bundle(
                "    val onBack: () -> Unit,\n    val onX: () -> Unit = { println() },\n    val once: () -> Unit = {},",
            ),
        ).shouldBeEmpty()
    }

    @Test
    fun allowsALineWithAJustification() {
        violationsOf(bundle("    val onBack: () -> Unit = {}, // justified: preview only never wired")).shouldBeEmpty()
        violationsOf(composable("    a: ScreenActions = X, // justified: preview only never wired")).shouldBeEmpty()
    }

    @Test
    fun rejectsAJustificationWithoutAReason() {
        violationsOf(bundle("    val onBack: () -> Unit = {}, // justified: nope")).shouldHaveSize(1)
        violationsOf(composable("    a: ScreenActions = X, // justified:")).shouldHaveSize(1)
    }

    @Test
    fun ignoresDefaultsInCommentsAndStrings() {
        violationsOf(
            "// data class A(val onBack: () -> Unit = {})\nval s = \"data class A(val onBack: () -> Unit = {})\"",
        ).shouldBeEmpty()
    }
}
