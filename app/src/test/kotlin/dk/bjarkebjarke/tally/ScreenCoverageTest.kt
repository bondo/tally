package dk.bjarkebjarke.tally

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import java.io.File

/**
 * M2-59 (owner decision 7576375018 item 1, F12): the coverage list in :app androidTest names, for every screen and
 * dialog root of the app, its root test tag and the emulator test that opens it, so a screen added later cannot go
 * without one. The check runs on the sources, as the emulator tests are not on this JVM's classpath. Its negative cases
 * run on small sources here; the last test runs it on the app.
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
        private fun InnerDialog() {}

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

    private val notCovered = """ScreenNotCovered("InnerDialog", "needs a flow nobody has written yet")"""

    private fun problems(
        entries: List<CoverageEntry> = ScreenCoverageCheck.entries(list),
        extraMain: String = "",
        excluded: String = notCovered,
    ): List<String> {
        val sources = main + extraMain
        return ScreenCoverageCheck.problems(
            ScreenCoverageCheck.screens(sources),
            ScreenCoverageCheck.tags(sources),
            entries,
            ScreenCoverageCheck.exclusions(excluded),
            listOf(tests),
        )
    }

    @Test
    fun screensAreTheComposablesNamedScreenDialogDialogsOrSheetPrivateOnesToo() {
        ScreenCoverageCheck
            .screens(main + "@Composable\nfun ItemSheet() {}\n@Composable\ninternal fun XDialogs() {}")
            .shouldContainExactly(setOf("HomeScreen", "InnerDialog", "RenameListDialog", "ItemSheet", "XDialogs"))
    }

    @Test
    fun aScreensTagsAreTheConstantsItsOwnFileUsesAsATestTag() {
        ScreenCoverageCheck.tags(main) shouldBe
            mapOf(
                "HomeScreen" to setOf("home"),
                "InnerDialog" to setOf("home"),
                "RenameListDialog" to setOf("rename"),
            )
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
    fun aPrivateDialogWithNeitherAnEntryNorAnExclusionFails() {
        problems(excluded = "").single() shouldContain "InnerDialog"
    }

    @Test
    fun anExclusionNamingNoScreenFails() {
        problems(excluded = "$notCovered\nScreenNotCovered(\"GoneDialog\", \"left over after a rename\")")
            .single() shouldContain "GoneDialog"
    }

    @Test
    fun aScreenBothExcludedAndListedFails() {
        val both = "$notCovered\nScreenNotCovered(\"HomeScreen\", \"needs a flow nobody wrote\")"
        problems(excluded = both).single() shouldContain "HomeScreen"
    }

    @Test
    fun anExclusionNeedsAReasonOfThreeWords() {
        problems(excluded = """ScreenNotCovered("InnerDialog", "later")""").single() shouldContain "reason"
    }

    @Test
    fun aNewScreenInTheSourcesNeedsAnEntry() {
        problems(extraMain = "@Composable\nfun NewScreen() {}").single() shouldContain "NewScreen"
        val annotated = "@Composable\n@OptIn(ExperimentalMaterial3Api::class)\ninternal fun SecondScreen() {}"
        problems(extraMain = annotated).single() shouldContain "SecondScreen"
    }

    @Test
    fun everyScreenAndDialogRootOfTheAppHasAnEntryNamingAnExistingEmulatorTest() {
        val mainSources = kotlinSources(File("src/main/kotlin"))
        val testSources = kotlinSources(File("src/androidTest/kotlin")) + kotlinSources(File("../processdeath/src"))
        val list = File("src/androidTest/kotlin/dk/bjarkebjarke/tally/ScreenCoverage.kt").readText()
        val entries = ScreenCoverageCheck.entries(list)
        entries.shouldNotBeEmpty()
        val excluded = ScreenCoverageCheck.exclusions(list)
        ScreenCoverageCheck.screens(mainSources).size shouldBe entries.size + excluded.size
        ScreenCoverageCheck
            .problems(
                ScreenCoverageCheck.screens(mainSources),
                ScreenCoverageCheck.tags(mainSources),
                entries,
                excluded,
                testSources,
            ).shouldBeEmpty()
    }

    private fun kotlinSources(root: File): List<String> =
        root
            .walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .map { it.readText() }
            .toList()
}
