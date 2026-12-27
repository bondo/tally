package dk.bjarkebjarke.tally.home

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.testing.FakeLists
import dk.bjarkebjarke.tally.testing.FakeSessionState
import dk.bjarkebjarke.tally.testing.shown
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-383 LIST-02.5

/**
 * M2-383 (code review 5, LT-01): the keyboard's Done on New list only closes the keyboard. The type below the name
 * cannot be changed later, so the Create button alone makes the list.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class CreateListDoneKeyTest {
    @get:Rule
    val compose = createComposeRule()

    private val lists = FakeLists("sam")
    private val model = CreateListViewModel(lists, SavedStateHandle(), FakeSessionState())
    private var hidden = 0

    private val keyboard =
        object : SoftwareKeyboardController {
            override fun show() = Unit

            override fun hide() {
                hidden++
            }
        }

    private fun show() {
        model.open()
        compose.setContent {
            CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboard) {
                TallyTheme(false) { CreateListRoute(model) {} }
            }
        }
    }

    private fun stored() = runBlocking { lists.shown() }

    private fun pressDone() {
        compose.onNode(hasSetTextAction()).performImeAction()
        compose.waitForIdle()
    }

    @Test
    fun doneClosesTheKeyboardAndMakesNoListSoTheTypeCanStillBeChosen() {
        show()
        compose.onNode(hasSetTextAction()).performTextInput("Films")
        pressDone()
        stored() shouldBe emptyList()
        hidden shouldBe 1
        compose.onNodeWithText("New list").assertIsDisplayed()
        compose.onNodeWithText("Films").assertIsDisplayed()

        compose.onNodeWithText("Collection").performClick()
        compose.onNodeWithText("Create").performClick()
        compose.waitForIdle()
        stored().map { it.name to it.kind } shouldBe listOf("Films" to ListKind.COLLECTION)
    }

    @Test
    fun doneWithoutANameMakesNoListAndShowsNoError() {
        show()
        pressDone()
        compose.onNodeWithText("Enter a name").assertDoesNotExist()
        stored() shouldBe emptyList()
        hidden shouldBe 1
        compose.onNodeWithText("New list").assertIsDisplayed()
    }
}
