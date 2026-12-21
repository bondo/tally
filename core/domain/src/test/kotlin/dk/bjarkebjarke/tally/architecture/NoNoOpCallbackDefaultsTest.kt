package dk.bjarkebjarke.tally.architecture

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// trace: M2-89
class NoNoOpCallbackDefaultsTest {
    @TempDir
    lateinit var dir: File

    private fun violationsOf(code: String): List<String> {
        val file = File(dir, "ui/Screen.kt")
        file.parentFile.mkdirs()
        file.writeText("package sample\n\n$code\n")
        return ArchitectureRules.noOpCallbackDefaultViolations(dir)
    }

    private fun composable(params: String) = "@Composable\nfun Screen(\n$params\n) {}"

    @Test
    fun realSourcesHaveNoNoOpCallbackDefaults() {
        ArchitectureRules.noOpCallbackDefaultViolations(File("../../app/src/main")).shouldBeEmpty()
    }

    @Test
    fun scansMoreThanOneRealFile() {
        ArchitectureRules.scannedFileCount(File("../../app/src/main")) shouldBeGreaterThan 1
    }

    @Test
    fun reportsAnEmptyLambdaDefault() {
        violationsOf(composable("    onBack: () -> Unit = {},")).single().shouldContain("ui/Screen.kt:5:")
    }

    @Test
    fun reportsAOneArgumentNoOpDefault() {
        violationsOf(composable("    onPick: (String) -> Unit = { _ -> },")).shouldHaveSize(1)
    }

    @Test
    fun reportsATwoArgumentNoOpDefault() {
        violationsOf(composable("    onSet: (String, Boolean) -> Unit = { _, _ -> },")).shouldHaveSize(1)
    }

    @Test
    fun reportsEachOffendingParameterOnItsOwnLine() {
        val hits = violationsOf(composable("    onA: () -> Unit = {},\n    onB: () -> Unit = {},\n    x: Int = 1,"))
        hits.shouldHaveSize(2)
        hits[1].shouldContain(":6:")
    }

    @Test
    fun reportsAPrivateComposableWithGenericsAndAReceiver() {
        violationsOf("@Composable\nprivate fun <T> Foo.Screen(onBack: () -> Unit = {}) {}").shouldHaveSize(1)
    }

    @Test
    fun ignoresANonComposableFunction() {
        violationsOf("fun screen(\n    onBack: () -> Unit = {},\n) {}").shouldBeEmpty()
    }

    @Test
    fun ignoresAParameterNotNamedOnCapital() {
        violationsOf(
            composable("    onboarding: () -> Unit = {},\n    on: () -> Unit = {},\n    once: () -> Unit = {},"),
        ).shouldBeEmpty()
    }

    @Test
    fun ignoresANonEmptyDefaultLambda() {
        violationsOf(composable("    onBack: () -> Unit = { println() },\n    onX: (Int) -> Unit = { it + 1 },"))
            .shouldBeEmpty()
    }

    @Test
    fun ignoresAParameterWithNoDefault() {
        violationsOf(composable("    onBack: () -> Unit,\n    onNullable: (() -> Unit)? = null,")).shouldBeEmpty()
    }

    @Test
    fun ignoresAComposableSlotNotNamedOn() {
        violationsOf(composable("    household: @Composable (onBack: () -> Unit) -> Unit = {},")).shouldBeEmpty()
    }

    @Test
    fun allowsALineWithAJustification() {
        violationsOf(composable("    onBack: () -> Unit = {}, // justified: preview only never wired")).shouldBeEmpty()
    }

    @Test
    fun rejectsAJustificationWithoutAReason() {
        violationsOf(composable("    onBack: () -> Unit = {}, // justified: nope")).shouldHaveSize(1)
        violationsOf(composable("    onBack: () -> Unit = {}, // justified:")).shouldHaveSize(1)
    }

    @Test
    fun aJustificationOnAnotherLineDoesNotCount() {
        violationsOf(composable("    // justified: preview only never wired\n    onBack: () -> Unit = {},"))
            .shouldHaveSize(1)
    }

    @Test
    fun ignoresDefaultsInCommentsAndStrings() {
        violationsOf(
            "// @Composable fun A(onBack: () -> Unit = {})\nval s = \"@Composable fun A(onBack: () -> Unit = {})\"",
        ).shouldBeEmpty()
    }

    @Test
    fun reportsACallbackAfterAComparisonInAnEarlierDefault() {
        violationsOf("@Composable\nfun S(wide: Boolean = width > 600, onBack: () -> Unit = {}) {}").shouldHaveSize(1)
    }

    @Test
    fun reportsACallbackAfterAComparisonInsideADefaultLambda() {
        violationsOf(
            "@Composable\nfun S(onX: (Int) -> Unit = { if (it > 0) println() }, onBack: () -> Unit = {}) {}",
        ).shouldHaveSize(1)
    }

    @Test
    fun reportsACallbackAfterAGenericParameterWithTwoTypeArguments() {
        violationsOf(
            "@Composable\nfun S(m: Map<String, Int> = emptyMap(), onBack: () -> Unit = {}) {}",
        ).shouldHaveSize(1)
    }

    @Test
    fun acceptsAGenericCallbackTypeWithAnEmptyCommentFreeSignature() {
        violationsOf("@Composable\nfun S(m: Map<String, Int> = emptyMap(), onBack: () -> Unit) {}").shouldBeEmpty()
    }
}
