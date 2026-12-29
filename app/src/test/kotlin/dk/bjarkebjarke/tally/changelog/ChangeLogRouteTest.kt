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
import dk.bjarkebjarke.tally.domain.list.LoggedWhat
import dk.bjarkebjarke.tally.openlist.LostElsewhere
import dk.bjarkebjarke.tally.openlist.OpenListNotice
import dk.bjarkebjarke.tally.openlist.SeenNames
import dk.bjarkebjarke.tally.testing.FakeChangeLogs
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M3-24.5.8 LIST-08.6 LIST-08.11 LIST-08.12

/** M3-24.5.8: the route of the log of changes on its view model, with the fake of the port. */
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

    private fun model(uid: String = world.creator) =
        ChangeLogViewModel(world.logs(uid), ConnectivityUpdates { flowOf(true) })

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

    @Test
    fun aListThatTheOpenListFindsLostIsToldOfAndLeft() {
        write(1)
        show(model())
        compose.waitForIdle()
        backs shouldBe 0

        listGone = true
        compose.waitForIdle()

        said() shouldBe OpenListNotice.ListGone
        (backs > 0) shouldBe true
    }

    @Test
    fun afterShowOlderTheFocusIsOnTheFirstNewLine() {
        write(ChangeLog.PAGE + 5)
        show(model())

        tap("Show older")
        compose.waitForIdle()

        compose.onNode(isFocused() and hasAnyDescendant(hasText("Item 4", substring = true)), true).assertExists()
    }
}
