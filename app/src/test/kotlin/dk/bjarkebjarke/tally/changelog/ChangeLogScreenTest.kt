package dk.bjarkebjarke.tally.changelog

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.connectivity.OFFLINE_BANNER_TAG
import dk.bjarkebjarke.tally.domain.list.LogEnd
import dk.bjarkebjarke.tally.domain.list.LogText
import io.kotest.matchers.floats.shouldBeLessThan
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

// trace: M3-24.5.7 LIST-08.9 LIST-08.10 LIST-08.12

private const val EN = "en-rGB-w360dp-h2000dp"
private const val DA = "da-rDK-w360dp-h2000dp"

private fun empty(end: LogEnd) = ChangeLogUiState.Shown(LogText(emptyList(), end))

/** M3-24.5.7: the states of the log of changes without lines (flow.md 5.2, wireframes 67, 68 and 71). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = EN)
class ChangeLogScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private var backs = 0
    private var retries = 0
    private var state by mutableStateOf<ChangeLogUiState>(ChangeLogUiState.Loading)

    private fun show(first: ChangeLogUiState) {
        state = first
        compose.setContent {
            TallyTheme(false) {
                ChangeLogScreen(state, "Groceries", onBack = { backs++ }, onRetry = { retries++ })
            }
        }
    }

    private fun says(text: String) = compose.onNodeWithText(text, substring = true)

    private fun silent(vararg texts: String) = texts.forEach { says(it).assertDoesNotExist() }

    private val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
    private val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    private fun top(text: String) = says(text).fetchSemanticsNode().boundsInRoot.top

    private fun inOrder(vararg texts: String) =
        texts.toList().zipWithNext().forEach { (above, below) -> top(above) shouldBeLessThan top(below) }

    @Test
    fun theTitleAndBackStandOverEveryState() {
        show(ChangeLogUiState.Loading)
        val states =
            listOf(
                ChangeLogUiState.Loading,
                ChangeLogUiState.ListLost,
                ChangeLogUiState.NotOnPhone,
                ChangeLogUiState.Failed(offline = true, retrying = false),
                empty(LogEnd.SinceStart(null)),
            )

        states.forEach {
            state = it
            compose.onNodeWithText("Changes").assert(heading)
            compose.onNodeWithContentDescription("Back").performClick()
        }
        backs shouldBe states.size
    }

    @Test
    fun whileLoadingAndForALostListNothingStandsUnderTheTopBar() {
        show(ChangeLogUiState.Loading)

        silent("Groceries", "Try again", "Show older", "Offline")

        state = ChangeLogUiState.ListLost

        silent("Groceries", "Try again", "Show older", "Offline")
    }

    @Test
    fun offlineWithNothingOnThePhoneSaysThatItNeedsAConnection() {
        show(ChangeLogUiState.NotOnPhone)

        inOrder("Groceries", "are not on this phone yet")
        silent("Try again", "No changes recorded yet", "Offline:", "Show older")
    }

    @Test
    fun aFirstPageThatCouldNotBeReadHasTryAgainAndNeverSaysThereAreNoChanges() {
        show(ChangeLogUiState.Failed(offline = false, retrying = false))

        inOrder("Groceries", "Could not read the changes", "Try again")
        says("Could not read the changes").assert(polite)
        silent("No changes recorded yet", "Offline:")
        says("Try again").assertIsEnabled().performClick()
        retries shouldBe 1

        state = ChangeLogUiState.Failed(offline = true, retrying = true)

        says("Try again").assertIsNotEnabled()
        inOrder("Offline: some changes may be missing", "Groceries", "Could not read the changes")
    }

    @Test
    fun aListWithoutChangesSaysSo() {
        show(empty(LogEnd.SinceStart(null)))

        says("No changes recorded yet").assert(heading)
        inOrder(
            "Groceries",
            "No changes recorded yet",
            "Here you will see what is added",
            "older version of Tally",
        )
        silent("Show older", "Try again", "The log starts", "Offline:")
    }

    @Test
    fun anEmptyLogOfASharedListAlsoSaysSinceWhen() {
        show(empty(LogEnd.SinceShare(LocalDate.of(2026, 12, 1))).copy(offline = true))

        inOrder(
            "Offline: some changes may be missing",
            "Here you will see what is added",
            "The list was shared on 1 December 2026",
            "older version of Tally",
        )
    }

    @Test
    fun theListNameStandsClearOfTheOfflineBar() {
        show(ChangeLogUiState.Failed(offline = true, retrying = false))

        val bar = compose.onNodeWithTag(OFFLINE_BANNER_TAG).getBoundsInRoot()
        (says("Groceries").getBoundsInRoot().top - bar.bottom) shouldBe Spacing.s
    }

    @Test
    @Config(qualifiers = DA)
    fun theScreenIsInDanishToo() {
        show(ChangeLogUiState.Failed(offline = true, retrying = false))

        compose.onNodeWithText("Ændringer").assertExists()
        compose.onNodeWithContentDescription("Tilbage").assertExists()
        inOrder("Offline: nogle ændringer kan mangle", "Kunne ikke hente ændringerne", "Prøv igen")
    }
}
