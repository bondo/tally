package dk.bjarkebjarke.tally.home

import androidx.activity.ComponentActivity
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dk.bjarkebjarke.tally.TallyApp
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.start.StartUiState
import dk.bjarkebjarke.tally.testing.FakeLists
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** M2-30.4 (LIST-02): Create list opens the dialog; a created list opens its route (a stub until M2-31). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class CreateListNavigationTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val lists = FakeLists("sam")
    private val model = CreateListViewModel(lists)

    private fun stored() = runBlocking { lists.overview().first() }

    private fun show() =
        compose.setContent {
            TallyApp(
                StartUiState.Ready(StartStep.Home),
                onCreateList = model::open,
                createList = { onCreated -> CreateListRoute(model, onCreated) },
                openList = { id, onBack -> Button(onBack) { Text("OPEN $id") } },
            )
        }

    @Test
    fun createListOpensTheDialog() {
        show()
        compose.onNodeWithText("Create list").performClick()
        compose.onNodeWithText("New list").assertExists()
    }

    @Test
    fun aCreatedListOpensItsRouteAndBackReturnsToTheLists() {
        show()
        compose.onNodeWithText("Create list").performClick()
        compose.onNodeWithText("List name").performTextInput("Movies")
        compose.onNodeWithText("Create").performClick()
        compose.waitForIdle()
        val id = stored().single().id
        compose.onNodeWithText("OPEN $id").assertExists()
        compose.onNodeWithText("New list").assertDoesNotExist()
        compose.onNodeWithText("OPEN $id").performClick() // the stub's Back
        compose.waitForIdle()
        compose.onNodeWithText("Create list").assertExists()
        compose.onNodeWithText("OPEN $id").assertDoesNotExist()
    }

    /** System Back (gesture or button) is the only way out of the stub route in the app: it must reach the Lists. */
    @Test
    fun systemBackFromTheOpenedListReturnsToTheLists() {
        show()
        compose.onNodeWithText("Create list").performClick()
        compose.onNodeWithText("List name").performTextInput("Movies")
        compose.onNodeWithText("Create").performClick()
        compose.waitForIdle()
        val id = stored().single().id
        compose.onNodeWithText("OPEN $id").assertExists()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onNodeWithText("Create list").assertExists()
        compose.onNodeWithText("OPEN $id").assertDoesNotExist()
    }

    @Test
    fun anEmptyNameKeepsTheDialogAndOpensNothing() {
        show()
        compose.onNodeWithText("Create list").performClick()
        compose.onNodeWithText("Create").performClick()
        compose.onNodeWithText("Enter a name").assertExists()
        stored() shouldBe emptyList()
    }
}
