package dk.bjarkebjarke.tally.changelog

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.LineWhat
import dk.bjarkebjarke.tally.domain.list.LogEnd
import dk.bjarkebjarke.tally.domain.list.LogLine
import dk.bjarkebjarke.tally.domain.list.LogRow
import dk.bjarkebjarke.tally.domain.list.LogText
import dk.bjarkebjarke.tally.domain.list.Who
import io.kotest.matchers.floats.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

// trace: M3-24.5.7 LIST-08.9 LIST-08.10 LIST-08.12

private const val EN = "en-rGB-w360dp-h2000dp"
private const val DA = "da-rDK-w360dp-h2000dp"

private val zone = ZoneId.of("Europe/Copenhagen")
private val today = LocalDate.of(2026, 12, 10)

private val unsent =
    listOf(
        LogRow.Day(null),
        LogRow.Single(Who.Me, LogLine("log", "1", null, null, LineWhat.Checked("Butter", have = true))),
    )

private fun shown(
    rows: List<LogRow> = unsent,
    end: LogEnd = LogEnd.More(null),
) = ChangeLogUiState.Shown(LogText(rows, end))

/** M3-24.5.7: the screen of the log of changes and its states (flow.md 5.2, wireframes 66 to 68 and 71). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = EN)
class ChangeLogScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private var backs = 0
    private var retries = 0
    private var olders = 0
    private var problemsShown = 0
    private var state by mutableStateOf<ChangeLogUiState>(ChangeLogUiState.Loading)

    @Before
    fun hours() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
    }

    private fun show(
        first: ChangeLogUiState,
        addedNothing: Boolean = false,
    ) {
        state = first
        compose.setContent {
            TallyTheme(false) {
                ChangeLogScreen(
                    state,
                    "Groceries",
                    emptyMap(),
                    zone,
                    today,
                    onBack = { backs++ },
                    onRetry = { retries++ },
                    onShowOlder = { olders++ },
                    onProblemOver = { problemsShown++ },
                    addedNothing = addedNothing,
                )
            }
        }
    }

    private fun says(text: String) = compose.onNodeWithText(text, substring = true)

    private fun silent(vararg texts: String) = texts.forEach { says(it).assertDoesNotExist() }

    private val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
    private val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    private fun top(text: String) = says(text).fetchSemanticsNode().boundsInRoot.top

    private fun inOrder(vararg texts: String) =
        texts.toList().zipWithNext().forEach { (above, below) -> top(above) shouldBeLessThanOrEqual top(below) }

    @Test
    fun theTitleAndBackStandOverEveryState() {
        show(ChangeLogUiState.Loading)

        compose.onNodeWithText("Changes").assert(heading)
        compose.onNodeWithContentDescription("Back").performClick()
        backs shouldBe 1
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
        show(shown(emptyList(), LogEnd.SinceStart(null)))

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
        show(shown(emptyList(), LogEnd.SinceShare(LocalDate.of(2026, 12, 1))).copy(offline = true))

        inOrder(
            "Offline: some changes may be missing",
            "Here you will see what is added",
            "The list was shared on 1 December 2026",
            "older version of Tally",
        )
    }

    @Test
    fun offlineTheLinesStayUnderABarAndShowOlderIsOn() {
        show(shown().copy(offline = true))

        inOrder("Offline: some changes may be missing", "Groceries", "You ticked “Butter”", "Show older")
        silent("Some changes could not be loaded")
        says("Show older").assertIsEnabled().performClick()
        olders shouldBe 1
    }

    @Test
    fun aFailedReadAfterOfflineHasANoticeAboveTheLinesAndNoShowOlder() {
        show(shown().copy(unread = true))

        inOrder("Some changes could not be loaded", "Try again", "Groceries", "You ticked “Butter”")
        says("Some changes could not be loaded").assert(polite)
        silent("Show older", "Offline:")
        says("Try again").assertIsEnabled().performClick()
        retries shouldBe 1

        state = shown().copy(unread = true, retrying = true)

        says("Try again").assertIsNotEnabled()

        state = shown()

        silent("Some changes could not be loaded", "Try again")
        says("Show older").assertIsEnabled()
    }

    @Test
    fun theNoticeIsReadAgainWhenARetryFails() {
        show(shown().copy(unread = true))

        fun node() = says("Some changes could not be loaded").assert(polite).fetchSemanticsNode().id
        val first = node()
        state = shown().copy(unread = true, retrying = true)
        node() shouldBe first

        state = shown().copy(unread = true)

        node() shouldNotBe first
    }

    @Test
    fun showOlderIsOffWhileOlderOnesLoad() {
        show(shown().copy(loadingOlder = true))

        says("Show older").assertIsNotEnabled()
    }

    @Test
    fun aShowOlderThatNeedsAConnectionSaysSoAndIsThenForgotten() {
        show(shown().copy(offline = true, problem = OlderProblem.NeedsConnection))

        says("This needs a connection").assertExists()
        problemsShown shouldBe 0

        compose.mainClock.advanceTimeBy(20_000)

        problemsShown shouldBe 1
    }

    @Test
    fun aShowOlderThatFailedSaysSo() {
        show(shown().copy(problem = OlderProblem.Unread))

        says("Could not read older changes. Try again.").assertExists()
        says("You ticked “Butter”").assertExists()
    }

    @Test
    fun movesOnlySayHowFarBackItLookedAndAreNotTheEmptyState() {
        show(shown(emptyList(), LogEnd.More(Instant.parse("2026-12-03T14:05:00+01:00"))))

        says("No changes to show back to 3 December, 14:05.").assertExists()
        silent("No changes recorded yet")
        says("Show older").assertIsEnabled()
    }

    @Test
    fun aTapThatAddedNoLineSaysHowFarBackItLooked() {
        show(shown(end = LogEnd.More(Instant.parse("2026-12-03T14:05:00+01:00"))), addedNothing = true)

        inOrder("You ticked “Butter”", "No changes to show back to 3 December, 14:05.", "Show older")
    }

    @Test
    @Config(qualifiers = DA)
    fun theScreenIsInDanishToo() {
        show(shown().copy(offline = true))

        compose.onNodeWithText("Ændringer").assertExists()
        compose.onNodeWithContentDescription("Tilbage").assertExists()
        says("Offline: nogle ændringer kan mangle").assertExists()
    }
}
