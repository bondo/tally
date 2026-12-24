package dk.bjarkebjarke.tally.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import dk.bjarkebjarke.tally.HomeScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.openlist.HomeNotice
import dk.bjarkebjarke.tally.openlist.OpenListNotice
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-33 SYNC-02.4 SYNC-02.5
// trace: M2-128.1 SYNC-02.4 SYNC-02.5 SYNC-02.6

/** M2-33: the home says why the open list was left, once; M2-128: and which changes were lost on lists not open. */
@RunWith(RobolectricTestRunner::class)
class HomeListGoneMessageTest {
    @get:Rule
    val compose = createComposeRule()

    private var shown = 0

    private fun show(notice: OpenListNotice?) =
        compose.setContent {
            TallyTheme(false) { HomeScreenNoOps(notice = notice?.let { HomeNotice(it) { shown++ } }) }
        }

    @Test
    @Config(qualifiers = "en")
    fun aListThatIsGoneIsToldOnceInEnglish() {
        show(OpenListNotice.ListGone)
        compose.onNodeWithText("This list is no longer available").assertIsDisplayed()
        shown shouldBe 0 // still up: the same loss told again meanwhile is not a second message
        compose.mainClock.advanceTimeBy(10_000)
        compose.onNodeWithText("This list is no longer available").assertDoesNotExist()
        shown shouldBe 1
    }

    @Test
    @Config(qualifiers = "en")
    fun aSecondMessageWithTheSameTextIsShownInFullToo() {
        var notice by mutableStateOf(HomeNotice(OpenListNotice.ListGone) {})
        compose.setContent { TallyTheme(false) { HomeScreenNoOps(notice = notice) } }
        compose.mainClock.advanceTimeBy(3_000)
        notice = HomeNotice(OpenListNotice.ListGone) { shown++ }
        compose.mainClock.advanceTimeBy(3_000) // the first one's time is over
        compose.onNodeWithText("This list is no longer available").assertIsDisplayed()
        shown shouldBe 0
        compose.mainClock.advanceTimeBy(10_000)
        shown shouldBe 1
    }

    @Test
    @Config(qualifiers = "da")
    fun aListThatIsGoneIsToldInDanish() {
        show(OpenListNotice.ListGone)
        compose.onNodeWithText("Listen er ikke længere tilgængelig").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun refusedChangesAreToldOnTheHomeInEnglish() {
        show(OpenListNotice.ChangesDropped(1))
        compose.onNodeWithText("1 change could not be saved").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "da")
    fun refusedChangesAreToldOnTheHomeInDanish() {
        show(OpenListNotice.ChangesDropped(2))
        compose.onNodeWithText("2 ændringer kunne ikke gemmes").assertIsDisplayed()
    }

    // trace: M2-213 SYNC-02.7
    @Test
    @Config(qualifiers = "en")
    fun changesLostOverARestartAreToldInOneGeneralMessageInEnglish() {
        show(OpenListNotice.ChangesLost)
        compose.onNodeWithText("Some changes could not be saved").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "da")
    fun changesLostOverARestartAreToldInOneGeneralMessageInDanish() {
        show(OpenListNotice.ChangesLost)
        compose.onNodeWithText("Nogle ændringer kunne ikke gemmes").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun withoutANoticeThereIsNoMessage() {
        show(null)
        compose.onNodeWithText("This list is no longer available").assertDoesNotExist()
        shown shouldBe 0
    }
}
