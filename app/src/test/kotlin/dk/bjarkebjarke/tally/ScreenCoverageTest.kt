package dk.bjarkebjarke.tally

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import java.io.File

// trace: M2-59.1

/**
 * M2-59 (F12): the coverage list in :app androidTest has an entry for every screen and dialog root, naming an existing
 * emulator test. Negative cases run on small sources; the last test runs the check on the app.
 */
class ScreenCoverageTest {
    private val home =
        """
        const val HOME_TAG = "home"
        const val UNUSED_TAG = "unused"

        @Composable
        fun HomeScreen(x: Int) {
            Box(Modifier.testTag(HOME_TAG))
        }

        @Composable
        private fun InnerScreen() {}

        @Composable
        fun HomeScreenPreview() {}

        fun NotComposableScreen() {}
        """.trimIndent()

    private val rename =
        """
        const val RENAME_TAG = "rename"

        @Composable
        internal fun RenameListDialog() {
            Modifier.testTag(Tags.RENAME_TAG).testTag(PREFIX + id)
        }
        """.trimIndent()

    private val main = listOf(home, rename)

    private val tests =
        """
        class HomeTest {
            @Test
            fun opensHome() {}

            fun notATest() {}
        }

        class AnnotatedTest {
            @Test(timeout = 1000L)
            @LargeTest
            fun opensIt() {}
        }

        class OtherTest {
            @Test
            fun inAnotherClass() {}
        }
        """.trimIndent()

    private val list =
        """
        val SCREEN_COVERAGE = listOf(
            ScreenCoverage("HomeScreen", "home", "HomeTest#opensHome"),
            ScreenCoverage(
                "RenameListDialog",
                "rename",
                "HomeTest#opensHome",
            ),
        )
        """.trimIndent()

    private fun problems(
        entries: List<CoverageEntry> = ScreenCoverageCheck.entries(list),
        extraMain: String = "",
    ): List<String> {
        val sources = main + extraMain
        return ScreenCoverageCheck.problems(ScreenCoverageCheck.appRoots(sources), entries, listOf(tests))
    }

    @Test
    fun screensAreTheNonPrivateComposablesNamedScreenDialogDialogsOrSheet() {
        ScreenCoverageCheck
            .screens(main + "@Composable\nfun ItemSheet() {}\n@Composable\ninternal fun XDialogs() {}")
            .shouldContainExactly(setOf("HomeScreen", "RenameListDialog", "ItemSheet", "XDialogs"))
    }

    @Test
    fun aScreensTagsAreTheConstantsItsOwnFileUsesAsATestTag() {
        ScreenCoverageCheck.tags(main) shouldBe
            mapOf("HomeScreen" to setOf("home"), "RenameListDialog" to setOf("rename"))
    }

    @Test
    fun aTagOfAnotherScreenFails() {
        withHome { it.copy(tag = "rename") }.single() shouldContain "rename"
    }

    @Test
    fun aTagDeclaredInAnotherFileCountsWhenTheScreensFileUsesIt() {
        val user = "@Composable\nfun UserScreen() { Modifier.testTag(HOME_TAG) }"
        ScreenCoverageCheck.tags(main + user)["UserScreen"] shouldBe setOf("home")
    }

    @Test
    fun aTestWithArgumentsOrOtherAnnotationsIsFound() {
        withHome { it.copy(test = "AnnotatedTest#opensIt") }.shouldBeEmpty()
    }

    @Test
    fun aTestInAnotherClassOfTheFileIsNotTheTestOfThisOne() {
        withHome { it.copy(test = "HomeTest#inAnotherClass") }.single() shouldContain "HomeTest#inAnotherClass"
    }

    @Test
    fun theEntriesAreReadFromTheListSourceOnOneLineOrSeveral() {
        ScreenCoverageCheck.entries(list).shouldContainExactly(
            CoverageEntry("HomeScreen", "home", "HomeTest#opensHome"),
            CoverageEntry("RenameListDialog", "rename", "HomeTest#opensHome"),
        )
    }

    @Test
    fun aCompleteListHasNoProblems() {
        problems().shouldBeEmpty()
    }

    @Test
    fun aScreenWithNoEntryFails() {
        val missing = problems(ScreenCoverageCheck.entries(list).dropLast(1))
        missing.single() shouldContain "RenameListDialog"
        missing.single() shouldContain "no entry"
    }

    /** The list with the home screen's entry changed by [change]. */
    private fun withHome(change: (CoverageEntry) -> CoverageEntry): List<String> =
        problems(ScreenCoverageCheck.entries(list).map { if (it.screen == "HomeScreen") change(it) else it })

    @Test
    fun anEntryNamingAMissingTestFails() {
        withHome { it.copy(test = "HomeTest#gone") }.single() shouldContain "HomeTest#gone"
        withHome { it.copy(test = "GoneTest#opensHome") }.single() shouldContain "GoneTest#opensHome"
        withHome { it.copy(test = "HomeTest#notATest") }.single() shouldContain "HomeTest#notATest"
    }

    @Test
    fun anEntryForATagNoScreenUsesFails() {
        withHome { it.copy(tag = "unused") }.single() shouldContain "unused"
        withHome { it.copy(tag = "nowhere") }.single() shouldContain "nowhere"
    }

    @Test
    fun anEntryForAScreenThatDoesNotExistFails() {
        val entries = ScreenCoverageCheck.entries(list) + CoverageEntry("GoneScreen", "home", "HomeTest#opensHome")
        problems(entries).first() shouldContain "GoneScreen"
    }

    @Test
    fun aScreenWithTwoEntriesFails() {
        val entries = ScreenCoverageCheck.entries(list)
        problems(entries + entries.first()).single() shouldContain "twice"
    }

    @Test
    fun aNewScreenInTheSourcesNeedsAnEntry() {
        problems(extraMain = "@Composable\nfun NewScreen() {}").single() shouldContain "NewScreen"
        val annotated = "@Composable\n@OptIn(ExperimentalMaterial3Api::class)\ninternal fun SecondScreen() {}"
        problems(extraMain = annotated).single() shouldContain "SecondScreen"
    }

    private val privateDialog = "@Composable\nprivate fun HiddenDialog() {}"

    private fun problemsWith(
        vararg extraMain: String,
        entries: List<CoverageEntry> = ScreenCoverageCheck.entries(list),
        exclusions: List<ScreenExclusion> = emptyList(),
    ): List<String> {
        val sources = main + extraMain
        return ScreenCoverageCheck.problems(ScreenCoverageCheck.appRoots(sources), entries, listOf(tests), exclusions)
    }

    @Test
    fun aPrivateDialogIsARootButAPrivateScreenIsNot() {
        ScreenCoverageCheck.screens(main + privateDialog) shouldBe
            setOf("HomeScreen", "RenameListDialog", "HiddenDialog")
    }

    @Test
    fun aPrivateDialogWithNoEntryOrExclusionFails() {
        problemsWith(privateDialog).single() shouldContain "HiddenDialog"
    }

    @Test
    fun aPrivateDialogWithAnExclusionHasNoProblems() {
        problemsWith(privateDialog, exclusions = listOf(ScreenExclusion("HiddenDialog", "no flow reaches it yet")))
            .shouldBeEmpty()
    }

    @Test
    fun anExclusionForNoScreenFails() {
        problemsWith(exclusions = listOf(ScreenExclusion("GoneDialog", "no flow reaches it yet")))
            .single() shouldContain "GoneDialog"
    }

    @Test
    fun aScreenBothExcludedAndListedFails() {
        problemsWith(exclusions = listOf(ScreenExclusion("HomeScreen", "no flow reaches it yet")))
            .single() shouldContain "both"
    }

    @Test
    fun anExclusionReasonOfFewerThanThreeWordsFails() {
        problemsWith(privateDialog, exclusions = listOf(ScreenExclusion("HiddenDialog", "later")))
            .single() shouldContain "reason"
        problemsWith(privateDialog, exclusions = listOf(ScreenExclusion("HiddenDialog", "no flow 12 3")))
            .single() shouldContain "reason"
    }

    @Test
    fun theExclusionsAreReadFromTheListSource() {
        val source = "ScreenNotCovered(\n \"AErrorDialog\",\n \"a failed check has no flow\",\n)"
        ScreenCoverageCheck.exclusions(source).shouldContainExactly(
            ScreenExclusion("AErrorDialog", "a failed check has no flow"),
        )
    }

    @Test
    fun twoRootsOfOneNameInDifferentFilesFail() {
        val other = "@Composable\nprivate fun HomeScreenDialog() {}"
        val a = "@Composable\nprivate fun SameDialog() {}"
        val b = "@Composable\ninternal fun SameDialog() {}"
        ScreenCoverageCheck.sharedNames(listOf(a, b)) shouldBe setOf("SameDialog")
        ScreenCoverageCheck.sharedNames(listOf(a, other)).shouldBeEmpty()
        ScreenCoverageCheck.sharedNames(listOf(a + "\n" + a)).shouldBeEmpty()
        val entries = ScreenCoverageCheck.entries(list) + CoverageEntry("SameDialog", "home", "HomeTest#opensHome")
        problemsWith(a, b, entries = entries).joinToString("\n") shouldContain "SameDialog: two files declare a root"
    }

    @Test
    fun everyScreenAndDialogRootOfTheAppHasAnEntryNamingAnExistingEmulatorTest() {
        val mainSources = kotlinSources(File("src/main/kotlin"))
        val testSources = kotlinSources(File("src/androidTest/kotlin")) + kotlinSources(File("../processdeath/src"))
        val list = File("src/androidTest/kotlin/dk/bjarkebjarke/tally/ScreenCoverage.kt").readText()
        val entries = ScreenCoverageCheck.entries(list)
        val exclusions = ScreenCoverageCheck.exclusions(list)
        entries.shouldNotBeEmpty()
        ScreenCoverageCheck.screens(mainSources).size shouldBe entries.size + exclusions.size
        ScreenCoverageCheck
            .problems(ScreenCoverageCheck.appRoots(mainSources), entries, testSources, exclusions)
            .shouldBeEmpty()
    }

    private fun kotlinSources(root: File): List<String> =
        root
            .walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .map { it.readText() }
            .toList()
}
