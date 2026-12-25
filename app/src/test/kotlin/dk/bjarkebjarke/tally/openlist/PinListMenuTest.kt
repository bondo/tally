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

// trace: M2-197.3 LIST-05.1 LIST-05.2 LIST-05.7

private fun state(pinned: Boolean) =
    OpenListUiState.Loaded(
        "Board games",
        ListKind.PLAIN,
        Progress(0, 0),
        Sharing.Shared("Anna"),
        emptyList(),
        filter = ItemFilter.ALL,
        empty = true,
        pinned = pinned,
    )

/** M2-197.3: the list menu offers Pin, or Unpin when the list is pinned, and the messages of both and of the limit. */
@RunWith(RobolectricTestRunner::class)
class PinListMenuTest {
    @get:Rule
    val compose = createComposeRule()

    private val chosen = mutableListOf<Boolean>()

    private fun choose(
        pinned: Boolean,
        menu: String,
        entry: String,
        other: String,
    ) {
        compose.setContent { TallyTheme(false) { OpenListScreenNoOps(state(pinned), onPin = { chosen += it }) } }
        compose.onNodeWithContentDescription(menu).performClick()
        compose.onAllNodesWithText(other).assertCountEquals(0)
        compose.onNodeWithText(entry).performClick()
        chosen shouldBe listOf(!pinned)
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
    fun anUnpinnedListOffersPin() = choose(false, "List menu", "Pin list", "Unpin list")

    @Test
    @Config(qualifiers = "en")
    fun aPinnedListOffersUnpin() = choose(true, "List menu", "Unpin list", "Pin list")

    @Test
    @Config(qualifiers = "da")
    fun thePinEntryIsInDanish() = choose(false, "Listemenu", "Fastgør liste", "Frigør liste")

    @Test
    @Config(qualifiers = "da")
    fun theUnpinEntryIsInDanish() = choose(true, "Listemenu", "Frigør liste", "Fastgør liste")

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
