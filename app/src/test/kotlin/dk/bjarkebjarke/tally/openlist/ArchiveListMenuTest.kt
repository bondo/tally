package dk.bjarkebjarke.tally.openlist

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dk.bjarkebjarke.tally.OpenListScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-199.3.3 LIST-06.1 LIST-06.4 LIST-01.8

private fun state(
    archived: Boolean,
    readOnly: Boolean = false,
) = OpenListUiState.Loaded(
    "Board games",
    ListKind.PLAIN,
    Progress(0, 0),
    Sharing.Shared("Anna"),
    emptyList(),
    filter = ItemFilter.ALL,
    empty = true,
    archived = archived,
    readOnly = readOnly,
)

/** M2-199.3.3: the list menu offers Archive, or Bring back without Pin on an archived list; and their messages. */
@RunWith(RobolectricTestRunner::class)
class ArchiveListMenuTest {
    @get:Rule
    val compose = createComposeRule()

    private val chosen = mutableListOf<Boolean>()

    private fun choose(
        state: OpenListUiState.Loaded,
        menu: String,
        entry: String,
        absent: List<String>,
    ) {
        compose.setContent { TallyTheme(false) { OpenListScreenNoOps(state, onArchive = { chosen += it }) } }
        compose.onNodeWithContentDescription(menu).performClick()
        absent.forEach { compose.onAllNodesWithText(it).assertCountEquals(0) }
        compose.onNodeWithText(entry).performClick()
        chosen shouldBe listOf(!state.archived)
        compose.onAllNodesWithText(entry).assertCountEquals(0)
    }

    private fun says(
        notice: OpenListNotice,
        text: String,
    ) {
        compose.setContent { TallyTheme(false) { OpenListScreenNoOps(state(false), notice = notice) } }
        compose.onNodeWithText(text).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun aListOffersArchive() = choose(state(false), "List menu", "Archive list", listOf("Bring back"))

    @Test
    @Config(qualifiers = "en")
    fun anArchivedListOffersBringBackAndNoPin() =
        choose(state(true), "List menu", "Bring back", listOf("Archive list", "Pin list", "Unpin list"))

    @Test
    @Config(qualifiers = "en")
    fun aReadOnlyListOffersArchive() = choose(state(false, true), "List menu", "Archive list", listOf("Rename list"))

    @Test
    @Config(qualifiers = "en")
    fun aReadOnlyArchivedListOffersBringBack() =
        choose(state(true, true), "List menu", "Bring back", listOf("Pin list", "Rename list"))

    @Test
    @Config(qualifiers = "da")
    fun theArchiveEntryIsInDanish() = choose(state(false), "Listemenu", "Arkivér liste", listOf("Hent tilbage"))

    @Test
    @Config(qualifiers = "da")
    fun theBringBackEntryIsInDanish() = choose(state(true), "Listemenu", "Hent tilbage", listOf("Arkivér liste"))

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
