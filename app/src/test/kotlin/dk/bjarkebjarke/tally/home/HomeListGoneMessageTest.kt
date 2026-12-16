package dk.bjarkebjarke.tally.home

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import dk.bjarkebjarke.tally.HomeScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-33 SYNC-02.4 SYNC-02.5

/** M2-33: the home says why the open list was left, once. */
@RunWith(RobolectricTestRunner::class)
class HomeListGoneMessageTest {
    @get:Rule
    val compose = createComposeRule()

    private var shown = 0

    @Test
    @Config(qualifiers = "en")
    fun aListThatIsGoneIsToldOnceInEnglish() {
        compose.setContent { TallyTheme(false) { HomeScreenNoOps(onListNotice = { shown++ }) } }
        compose.onNodeWithText("This list is no longer available").assertIsDisplayed()
        shown shouldBe 1
    }

    @Test
    @Config(qualifiers = "da")
    fun aListThatIsGoneIsToldInDanish() {
        compose.setContent { TallyTheme(false) { HomeScreenNoOps(onListNotice = { shown++ }) } }
        compose.onNodeWithText("Listen er ikke længere tilgængelig").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun withoutANoticeThereIsNoMessage() {
        compose.setContent { TallyTheme(false) { HomeScreenNoOps() } }
        compose.onNodeWithText("This list is no longer available").assertDoesNotExist()
        shown shouldBe 0
    }
}
