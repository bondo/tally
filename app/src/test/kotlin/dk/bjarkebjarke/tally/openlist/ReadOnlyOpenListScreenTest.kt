package dk.bjarkebjarke.tally.openlist

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dk.bjarkebjarke.tally.OpenListScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import dk.bjarkebjarke.tally.update.MARKET_URL
import dk.bjarkebjarke.tally.update.PLAY_URL
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

// trace: M2-80.3 LIST-01.8

private val ROWS = listOf(ListItem("1", "Bell", false, 1984, null, "u", Instant.EPOCH, Instant.EPOCH, "u"))

private fun state(readOnly: Boolean) =
    OpenListUiState.Loaded(
        "Christmas mobiles",
        ListKind.COLLECTION,
        Progress(0, 1),
        Sharing.Private,
        ROWS,
        filter = ItemFilter.ALL,
        empty = false,
        mine = true,
        household = "Home",
        readOnly = readOnly,
    )

/** M2-80.3 (LIST-01.8): a list with a newer schemaVersion hides every edit control and says to update the app. */
@RunWith(RobolectricTestRunner::class)
class ReadOnlyOpenListScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private var added = 0
    private val edits = mutableListOf<String>()
    private val ticks = mutableListOf<Pair<String, Boolean>>()

    private val opened = mutableListOf<String>()
    private var uriHandler: UriHandler =
        object : UriHandler {
            override fun openUri(uri: String) {
                opened += uri
            }
        }

    private fun show(
        readOnly: Boolean,
        state: OpenListUiState = state(readOnly),
    ) = compose.setContent {
        CompositionLocalProvider(LocalUriHandler provides uriHandler) {
            TallyTheme(false) {
                OpenListScreenNoOps(
                    state,
                    onSetHave = { id, have -> ticks += id to have },
                    onEditItem = { edits += it },
                    onAddItem = { added++ },
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "en")
    fun aReadOnlyListShowsTheUpdatePromptAndNoEditControls() {
        show(true)
        compose.onNodeWithText("Update the app to edit this list").assertIsDisplayed()
        compose.onNodeWithText("Get the update").assertIsDisplayed()
        compose.onAllNodesWithText("Add item").assertCountEquals(0)
    }

    // trace: M2-197.5 LIST-05.1 LIST-01.8
    // trace: M2-199.3.3.1 LIST-06.1 LIST-01.8
    @Test
    @Config(qualifiers = "en")
    fun aReadOnlyListsMenuHasPinAndArchiveAlone() = menuHasAlone("Pin list", state(true))

    // trace: M2-197.5 LIST-05.2 LIST-01.8
    // trace: M2-199.3.3.1 LIST-06.1 LIST-01.8
    @Test
    @Config(qualifiers = "en")
    fun aPinnedReadOnlyListsMenuHasUnpinAndArchiveAlone() = menuHasAlone("Unpin list", state(true).copy(pinned = true))

    private fun menuHasAlone(
        entry: String,
        state: OpenListUiState,
    ) {
        show(true, state)
        compose.onNodeWithContentDescription("List menu").performClick()
        compose.onNodeWithText(entry).assertIsDisplayed()
        compose.onNodeWithText("Archive list").assertIsDisplayed()
        listOf("Rename list", "Share with household", "Stop sharing", "Delete list").forEach {
            compose.onAllNodesWithText(it).assertCountEquals(0)
        }
    }

    @Test
    @Config(qualifiers = "en")
    fun aReadOnlyListsItemsCannotBeTickedOrOpenedForEdit() {
        show(true)
        compose.onNodeWithText("Bell").assertIsDisplayed()
        compose.onNodeWithText("Bell").performClick()
        edits shouldBe emptyList()
        ticks shouldBe emptyList()
        compose.onAllNodesWithContentDescription("I have it: Bell").assertCountEquals(1)
        compose.onAllNodesWithContentDescription("I have it: Bell")[0].assertIsNotEnabled()
    }

    @Test
    @Config(qualifiers = "en")
    fun theUpdateButtonOpensTheStoreListing() {
        show(true)
        compose.onNodeWithText("Get the update").performClick()
        opened shouldBe listOf(MARKET_URL)
    }

    @Test
    @Config(qualifiers = "en")
    fun theHttpsPlayPageIsTriedWhenNoStoreHandlesTheMarketLink() {
        val tried = mutableListOf<String>()
        uriHandler =
            object : UriHandler {
                override fun openUri(uri: String) {
                    tried += uri
                    require(!uri.startsWith("market:")) { "No activity found" }
                    opened += uri
                }
            }
        show(true)
        compose.onNodeWithText("Get the update").performClick()
        tried shouldBe listOf(MARKET_URL, PLAY_URL)
        opened shouldBe listOf(PLAY_URL)
    }

    @Test
    @Config(qualifiers = "en")
    fun anEmptyReadOnlyListDoesNotTellToAddTheFirstItem() {
        show(true, state(true).copy(rows = emptyList(), items = emptyList(), empty = true))
        compose.onNodeWithText("Update the app to edit this list").assertIsDisplayed()
        compose.onNodeWithText("This list is empty").assertIsDisplayed()
        compose.onAllNodesWithText("Add the first item", substring = true).assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "en")
    fun anEmptyEditableListStillTellsToAddTheFirstItem() {
        show(false, state(false).copy(rows = emptyList(), items = emptyList(), empty = true))
        compose.onNodeWithText("Add the first item. You can add years now or later.").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "da")
    fun theUpdatePromptIsInDanish() {
        show(true)
        compose.onNodeWithText("Opdater appen for at redigere denne liste").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun anEditableListKeepsEveryControlAndShowsNoPrompt() {
        show(false)
        compose.onNodeWithText("Add item").assertIsDisplayed()
        compose.onAllNodesWithContentDescription("List menu").assertCountEquals(1)
        compose.onAllNodesWithText("Update the app to edit this list").assertCountEquals(0)
        compose.onNodeWithText("Bell").performClick()
        edits shouldBe listOf("1")
    }
}
