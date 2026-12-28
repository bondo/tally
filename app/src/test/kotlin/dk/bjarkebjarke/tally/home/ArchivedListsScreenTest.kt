package dk.bjarkebjarke.tally.home

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-199.3.2 LIST-06.2

private val AWAY =
    listOf(
        ListRow("b", "Summer trip", Progress(1, 2), Sharing.Private),
        ListRow("c", "Old vinyl", Progress(1, 2), Sharing.Private),
    )

/** M2-199.3.2 (LIST-06.2, wireframe 53): the Archived screen. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class ArchivedListsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theArchivedScreenHasTheRowsAndBack() {
        var back = 0
        val tapped = mutableListOf<String>()
        compose.setContent {
            TallyTheme(false) {
                ArchivedListsScreen(AWAY, onBack = { back++ }, onOpenList = { tapped += it }, onShowType = {})
            }
        }
        compose.onNodeWithText("Archived").assertIsDisplayed()
        compose.onNodeWithText("Create list").assertDoesNotExist()
        compose.onNodeWithText("Old vinyl").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        tapped shouldBe listOf("c")
        back shouldBe 1
    }

    @Test
    @Config(qualifiers = "da")
    fun theTitleIsInDanishToo() {
        compose.setContent { TallyTheme(false) { ArchivedListsScreen(AWAY, {}, {}, {}) } }
        compose.onNodeWithText("Arkiveret").assertIsDisplayed()
    }
}
