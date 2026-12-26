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

// trace: M2-199.3.3 LIST-06.1 LIST-06.4 LIST-06.6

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

/** M2-199.3.3: the messages of an archive, of a bring back and of the limit, in both languages. */
@RunWith(RobolectricTestRunner::class)
class ArchiveMessagesTest {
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
    fun whereAnArchivedListIsIsSaid() =
        says(OpenListNotice.ListArchived("l1", "Board games"), "“Board games” moved to Archived")

    @Test
    @Config(qualifiers = "en")
    fun aBringBackIsSaid() = says(OpenListNotice.BroughtBack, "List brought back")

    @Test
    @Config(qualifiers = "en")
    fun theLimitIsSaid() = says(OpenListNotice.ArchiveFull, "You cannot archive more than 500 lists")

    @Test
    @Config(qualifiers = "da")
    fun whereAnArchivedListIsIsSaidInDanish() =
        says(OpenListNotice.ListArchived("l1", "Brætspil"), "»Brætspil« er flyttet til Arkiveret")

    @Test
    @Config(qualifiers = "da")
    fun aBringBackIsSaidInDanish() = says(OpenListNotice.BroughtBack, "Listen er hentet tilbage")

    @Test
    @Config(qualifiers = "da")
    fun theLimitIsSaidInDanish() = says(OpenListNotice.ArchiveFull, "Du kan højst arkivere 500 lister")
}
