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
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.core.app.ApplicationProvider
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.connectivity.OFFLINE_BANNER_TAG
import dk.bjarkebjarke.tally.domain.list.LineWhat
import dk.bjarkebjarke.tally.domain.list.LogEnd
import dk.bjarkebjarke.tally.domain.list.LogLine
import dk.bjarkebjarke.tally.domain.list.LogRow
import dk.bjarkebjarke.tally.domain.list.LogText
import dk.bjarkebjarke.tally.domain.list.Who
import dk.bjarkebjarke.tally.home.Heard
import io.kotest.matchers.floats.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

// trace: M3-24.5.7 LIST-08.9 LIST-08.10 LIST-08.12
// trace: M3-24.5.10 LIST-08.6 LIST-08.9 LIST-08.12

private const val EN = "en-rGB-w360dp-h2000dp"
private const val DA = "da-rDK-w360dp-h2000dp"

private const val SHORT = "en-rGB-w360dp-h640dp"

private val zone = ZoneId.of("Europe/Copenhagen")
private val today = LocalDate.of(2026, 12, 10)

private fun ticked(vararg names: String) =
    listOf(LogRow.Day(null)) +
        names.map { LogRow.Single(Who.Me, LogLine("log", it, null, null, LineWhat.Checked(it, have = true))) }

private val long = ticked(*Array(30) { "Item $it" })

private fun shown(
    rows: List<LogRow> = ticked("Butter"),
    end: LogEnd = LogEnd.More(null),
) = ChangeLogUiState.Shown(LogText(rows, end))

private fun empty(end: LogEnd) = shown(emptyList(), end)

/** M3-24.5.7 and M3-24.5.10: the screen of the log of changes (flow.md 5.2, wireframes 58 to 71). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = EN)
class ChangeLogScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private var backs = 0
    private var retries = 0
    private var olders = 0
    private var problemsShown = 0
    private var focuses = 0
    private var onScreen by mutableStateOf(true)
    private val heard = Heard()
    private var state by mutableStateOf<ChangeLogUiState>(ChangeLogUiState.Loading)

    @Before
    fun hours() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
    }

    private fun show(first: ChangeLogUiState) {
        state = first
        compose.setContent {
            TallyTheme(false) {
                if (onScreen) {
                    ChangeLogScreen(
                        state,
                        "Groceries",
                        emptyMap(),
                        zone,
                        today,
                        heard,
                        onBack = { backs++ },
                        onRetry = { retries++ },
                        onShowOlder = { olders++ },
                        onProblemOver = { problemsShown++ },
                        onFocus = { focuses++ },
                    )
                }
            }
        }
    }

    private fun scrollTo(index: Int) = compose.onNode(hasScrollToIndexAction()).performScrollToIndex(index)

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
        show(shown().copy(unread = true, told = 1))

        inOrder("Some changes could not be loaded", "Try again", "Groceries", "You ticked “Butter”")
        says("Some changes could not be loaded").assert(polite)
        silent("Show older", "Offline:")
        says("Try again").assertIsEnabled().performClick()
        retries shouldBe 1

        state = shown().copy(unread = true, retrying = true, told = 1)

        says("Try again").assertIsNotEnabled()

        state = shown()

        silent("Some changes could not be loaded", "Try again")
        says("Show older").assertIsEnabled()
    }

    @Test
    fun theNoticeIsReadAgainOnlyWithANewNumber() {
        show(shown().copy(unread = true, told = 1))

        fun node() = says("Some changes could not be loaded").assert(polite).fetchSemanticsNode().id
        val first = node()
        state = shown().copy(unread = true, retrying = true, told = 1)
        node() shouldBe first

        state = shown().copy(unread = true, told = 2)

        node() shouldNotBe first
    }

    @Test
    fun aNoticeThatWasReadIsNotReadAgainWhenTheScreenIsBuiltAnew() {
        show(shown().copy(unread = true, told = 1))
        onScreen = false
        compose.waitForIdle()

        onScreen = true

        says("Some changes could not be loaded").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
    }

    @Test
    @Config(qualifiers = SHORT)
    fun aNoticeThatComesOverALongLogAtItsTopIsOnScreen() {
        show(shown(long))

        state = shown(long).copy(unread = true, told = 1)

        says("Some changes could not be loaded").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = SHORT)
    fun scrolledDownANoticeLeavesThePlace() {
        show(shown(long))
        scrollTo(15)

        state = shown(long).copy(unread = true, told = 1)

        says("Item 13").assertIsDisplayed()
        silent("Some changes could not be loaded")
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

    // Native graphics: the legacy ones do not measure the text, so it would never wrap.
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "da-rDK-w320dp-h640dp", fontScale = 2f)
    fun theMessageDoesNotCoverShowOlderAtTheEndOfALongLog() {
        show(shown(long))
        // The end of the log, as far down as it goes.
        scrollTo(long.size + 1)

        state = shown(long).copy(problem = OlderProblem.Unread)

        val button = says("Vis ældre").getBoundsInRoot()
        val message = says("Kunne ikke").getBoundsInRoot()
        // The message's own padding stands over its text.
        button.bottom.value shouldBeLessThan (message.top - Spacing.l).value
    }

    @Test
    fun movesOnlySayHowFarBackItLookedAndAreNotTheEmptyState() {
        show(empty(LogEnd.More(Instant.parse("2026-12-03T14:05:00+01:00"))))

        says("No changes to show back to 3 December, 14:05.").assertExists()
        silent("No changes recorded yet")
        says("Show older").assertIsEnabled()
    }

    @Test
    fun aTapThatAddedNoLineSaysHowFarBackItLooked() {
        show(shown(end = LogEnd.More(Instant.parse("2026-12-03T14:05:00+01:00"))).copy(addedNothing = true))

        inOrder("You ticked “Butter”", "No changes to show back to 3 December, 14:05.", "Show older")
    }

    // trace: M3-24.5.11 LIST-08.6
    @Test
    fun theFirstNewLineGetsTheFocusAndItIsSaid() {
        show(shown().copy(firstNew = "log/Butter"))

        compose.onNode(isFocused()).assertTextContains("Butter", substring = true)
        focuses shouldBe 1
    }
}
