package dk.bjarkebjarke.tally.home

import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import dk.bjarkebjarke.tally.HomeScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-197.4 LIST-05.1

private val ROWS =
    listOf(
        ListRow("a", "Christmas mobiles", Progress(1, 2), Sharing.Private, pinned = true),
        ListRow("b", "Groceries", Progress(1, 2), Sharing.Private),
    )

/** M2-197.4: a pinned list's row has a pin that TalkBack reads with the row; other rows have none. */
@RunWith(RobolectricTestRunner::class)
class PinnedListRowTest {
    @get:Rule
    val compose = createComposeRule()

    private fun onlyThePinnedRowSays(label: String) {
        compose.setContent { TallyTheme(false) { HomeScreenNoOps(state = ListsUiState.Loaded(ROWS)) } }
        compose.onAllNodesWithContentDescription(label).assertCountEquals(1)
        compose.onNodeWithText("Christmas mobiles").assertContentDescriptionContains(label)
    }

    @Test
    @Config(qualifiers = "en")
    fun theMarkIsReadInEnglish() = onlyThePinnedRowSays("Pinned")

    @Test
    @Config(qualifiers = "da")
    fun theMarkIsReadInDanish() = onlyThePinnedRowSays("Fastgjort")
}
