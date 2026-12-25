package dk.bjarkebjarke.tally.openlist

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import dk.bjarkebjarke.tally.OpenListScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-197.3 LIST-05.1 LIST-05.2 LIST-05.7

private val state =
    OpenListUiState.Loaded(
        "Board games",
        ListKind.PLAIN,
        Progress(0, 0),
        Sharing.Shared("Anna"),
        emptyList(),
        filter = ItemFilter.ALL,
        empty = true,
    )

/** M2-197.3: the messages of a pin, of an unpin and of the limit, in both languages. */
@RunWith(RobolectricTestRunner::class)
class PinMessagesTest {
    @get:Rule
    val compose = createComposeRule()

    private fun says(
        notice: OpenListNotice,
        text: String,
    ) {
        compose.setContent { TallyTheme(false) { OpenListScreenNoOps(state, notice = notice) } }
        compose.onNodeWithText(text).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun aPinIsSaid() = says(OpenListNotice.Pinned, "List pinned")

    @Test
    @Config(qualifiers = "en")
    fun anUnpinIsSaid() = says(OpenListNotice.Unpinned, "List unpinned")

    @Test
    @Config(qualifiers = "en")
    fun theLimitIsSaid() = says(OpenListNotice.PinsFull, "You cannot pin more than 500 lists")

    @Test
    @Config(qualifiers = "da")
    fun aPinIsSaidInDanish() = says(OpenListNotice.Pinned, "Listen er fastgjort")

    @Test
    @Config(qualifiers = "da")
    fun anUnpinIsSaidInDanish() = says(OpenListNotice.Unpinned, "Listen er frigjort")

    @Test
    @Config(qualifiers = "da")
    fun theLimitIsSaidInDanish() = says(OpenListNotice.PinsFull, "Du kan højst fastgøre 500 lister")
}
