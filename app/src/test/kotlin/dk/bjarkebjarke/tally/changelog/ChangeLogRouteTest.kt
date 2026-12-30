package dk.bjarkebjarke.tally.changelog

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.connectivity.ConnectivityUpdates
import dk.bjarkebjarke.tally.domain.list.ChangeLog
import dk.bjarkebjarke.tally.domain.list.ChangeLogs
import dk.bjarkebjarke.tally.domain.list.LoggedWhat
import dk.bjarkebjarke.tally.domain.list.OpenChangeLog
import dk.bjarkebjarke.tally.openlist.LostElsewhere
import dk.bjarkebjarke.tally.openlist.OpenListNotice
import dk.bjarkebjarke.tally.openlist.SeenNames
import dk.bjarkebjarke.tally.testing.FakeChangeLogs
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId
import java.util.TimeZone

// trace: M3-24.5.12 LIST-08.6 LIST-08.12

/** M3-24.5.12: the route of the log of changes on its view model, with the fake of the port. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rGB-w360dp-h640dp")
class ChangeLogRouteTest {
    @get:Rule
    val compose = createComposeRule()

    private val world = FakeChangeLogs()
    private val elsewhere = LostElsewhere(SeenNames())
    private var backs = 0
    private var onScreen by mutableStateOf(true)
    private var listGone by mutableStateOf(false)
    private var changing = false

    private val phoneZone = TimeZone.getDefault()
    private val opened = mutableListOf<Pair<String, ZoneId>>()

    @After
    fun restoreZone() = TimeZone.setDefault(phoneZone)

    private fun model(uid: String = world.creator) =
        ChangeLogViewModel(recorded(world.logs(uid)), ConnectivityUpdates { flowOf(true) })

    private fun recorded(logs: ChangeLogs) =
        object : ChangeLogs {
            override fun open(
                listId: String,
                zone: ZoneId,
            ): OpenChangeLog {
                opened += listId to zone
                return logs.open(listId, zone)
            }
        }

    private fun write(count: Int) =
        runBlocking { repeat(count) { world.write(world.creator, LoggedWhat.Check(it % 2 == 0), "Item $it") } }

    private fun show(model: ChangeLogViewModel) =
        compose.setContent {
            TallyTheme(false) {
                if (onScreen) {
                    ChangeLogRoute(
                        model,
                        "l1",
                        "Groceries",
                        emptyMap(),
                        elsewhere,
                        onBack = { backs++ },
                        listGone = listGone,
                        changingConfigurations = { changing },
                    )
                }
            }
        }

    private fun said() = runBlocking { elsewhere.first.first()?.notice }

    private fun tap(text: String) {
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text))
        compose.onNodeWithText(text).performClick()
    }

    @Test
    fun itOpensTheLogAndClosesItWhenItLeaves() {
        write(1)
        val model = model()
        show(model)

        compose.onNodeWithText("Item 0", substring = true).assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        backs shouldBe 1

        onScreen = false
        compose.waitForIdle()

        model.uiState.value shouldBe ChangeLogUiState.Loading
    }

    @Test
    fun itOpensTheListWithThePhonesZone() {
        TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Auckland"))
        show(model())
        compose.waitForIdle()

        opened shouldBe listOf("l1" to ZoneId.of("Pacific/Auckland"))
    }

    @Test
    fun aConfigurationChangeKeepsTheLog() {
        write(1)
        val model = model()
        show(model)
        compose.waitForIdle()

        changing = true
        onScreen = false
        compose.waitForIdle()

        (model.uiState.value is ChangeLogUiState.Shown) shouldBe true
    }

    @Test
    fun aListThatTheLogFindsLostIsToldOfAndLeft() {
        show(model(world.member))
        compose.waitForIdle()

        said() shouldBe OpenListNotice.ListGone
        (backs > 0) shouldBe true
    }

    // The open list tells of its own loss; of a new list the server refused it says something else (SYNC-02.6).
    @Test
    fun aListThatTheOpenListFindsGoneIsLeftWithoutAMessageOfItsOwn() {
        write(1)
        show(model())
        compose.waitForIdle()
        backs shouldBe 0

        listGone = true
        compose.waitForIdle()

        said() shouldBe null
        (backs > 0) shouldBe true
    }

    @Test
    fun tryAgainReadsTheLogOnceMore() {
        write(1)
        runBlocking { world.failReads(world.member, true) }
        show(model())
        compose.onNodeWithText("Try again").assertExists()
        runBlocking { world.failReads(world.member, false) }

        compose.onNodeWithText("Try again").performClick()
        compose.mainClock.advanceTimeBy(MESSAGE_OVER_MS)
        compose.waitForIdle()

        compose.onNodeWithText("Item 0", substring = true).assertExists()
    }

    @Test
    fun afterShowOlderTheFocusIsOnTheFirstNewLine() {
        write(ChangeLog.PAGE + 5)
        val model = model()
        show(model)

        tap("Show older")
        compose.waitForIdle()

        compose.onNode(isFocused() and hasAnyDescendant(hasText("Item 4", substring = true)), true).assertExists()
        (model.uiState.value as ChangeLogUiState.Shown).firstNew shouldBe null
    }

    @Test
    fun theProblemOfShowOlderIsOverOnceItsMessageIsGone() {
        write(ChangeLog.PAGE + 5)
        val model = model()
        show(model)
        compose.waitForIdle()
        runBlocking { world.failReads(world.member, true) }

        tap("Show older")
        compose.onNodeWithText("Could not read older changes. Try again.").assertExists()
        compose.mainClock.advanceTimeBy(MESSAGE_OVER_MS)
        compose.waitForIdle()

        (model.uiState.value as ChangeLogUiState.Shown).problem shouldBe null
    }
}

private const val MESSAGE_OVER_MS = 60_000L
