package dk.bjarkebjarke.tally.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher.Companion.keyIsDefined
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import dk.bjarkebjarke.tally.HomeScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.ListValidation
import dk.bjarkebjarke.tally.domain.list.RefusedStep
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
// trace: M2-266 SYNC-02.3
// trace: M3-26 ITEM-06.3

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

    // trace: M2-375 SYNC-01.6
    @Test
    @Config(qualifiers = "en")
    fun aFullPhoneIsToldOnTheHomeInEnglish() {
        show(OpenListNotice.OutOfStorage)
        said("Your phone is out of storage. The change was not saved.")
    }

    @Test
    @Config(qualifiers = "da")
    fun aFullPhoneIsToldOnTheHomeInDanish() {
        show(OpenListNotice.OutOfStorage)
        said("Din telefon har ikke mere lagerplads. Ændringen blev ikke gemt.")
    }

    // trace: M2-213 SYNC-02.7
    @Test
    @Config(qualifiers = "en")
    fun changesLostOverARestartAreToldInOneGeneralMessageInEnglish() {
        show(OpenListNotice.ChangesLost)
        compose.onNodeWithText("Some changes could not be saved").assertIsDisplayed()
        compose.onNodeWithText("Undo").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "da")
    fun changesLostOverARestartAreToldInOneGeneralMessageInDanish() {
        show(OpenListNotice.ChangesLost)
        compose.onNodeWithText("Nogle ændringer kunne ikke gemmes").assertIsDisplayed()
    }

    /** The message is on screen and TalkBack is told of it: it sits in a live region. */
    private fun said(text: String) {
        compose.onNodeWithText(text).assertIsDisplayed()
        compose.onNode(hasAnyAncestor(keyIsDefined(SemanticsProperties.LiveRegion)) and hasText(text)).assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun aRemovedItemIsNamedWithItsListInEnglish() {
        show(OpenListNotice.ItemRemovedFrom("Milk", "Groceries"))
        said("“Milk” was removed from Groceries")
    }

    @Test
    @Config(qualifiers = "da")
    fun aRemovedItemIsNamedWithItsListInDanish() {
        show(OpenListNotice.ItemRemovedFrom("Mælk", "Indkøb"))
        said("»Mælk« er fjernet fra Indkøb")
    }

    @Test
    @Config(qualifiers = "en")
    fun aFullListIsNamedInEnglish() {
        show(OpenListNotice.NamedListFull("Groceries"))
        said("Groceries is full")
    }

    @Test
    @Config(qualifiers = "da")
    fun aFullListIsNamedInDanish() {
        show(OpenListNotice.NamedListFull("Indkøb"))
        said("Indkøb er fuld")
    }

    private fun notAdded(
        first: OpenListNotice,
        one: String,
        then: OpenListNotice,
        many: String,
    ) {
        var notice by mutableStateOf(HomeNotice(first) {})
        compose.setContent { TallyTheme(false) { HomeScreenNoOps(notice = notice) } }
        said(one)
        notice = HomeNotice(then) {}
        said(many)
    }

    // trace: M2-386 SYNC-02.9
    @Test
    @Config(qualifiers = "en")
    fun itemsNotAddedAreCountedInEnglish() =
        notAdded(
            OpenListNotice.ItemsNotAdded(1),
            "The list is full: 1 item was not added",
            OpenListNotice.ItemsNotAdded(6),
            "The list is full: 6 items were not added",
        )

    // trace: M2-386 SYNC-02.9
    @Test
    @Config(qualifiers = "da")
    fun itemsNotAddedAreCountedInDanish() =
        notAdded(
            OpenListNotice.ItemsNotAdded(1),
            "Listen er fuld: 1 ting blev ikke tilføjet",
            OpenListNotice.ItemsNotAdded(6),
            "Listen er fuld: 6 ting blev ikke tilføjet",
        )

    // trace: M2-386 SYNC-02.9
    @Test
    @Config(qualifiers = "en")
    fun itemsNotAddedToANamedListAreCountedInEnglish() =
        notAdded(
            OpenListNotice.ItemsNotAddedTo(1, "Groceries"),
            "Groceries is full: 1 item was not added",
            OpenListNotice.ItemsNotAddedTo(6, "Groceries"),
            "Groceries is full: 6 items were not added",
        )

    // trace: M2-386 SYNC-02.9
    @Test
    @Config(qualifiers = "da")
    fun itemsNotAddedToANamedListAreCountedInDanish() =
        notAdded(
            OpenListNotice.ItemsNotAddedTo(1, "Indkøb"),
            "Indkøb er fuld: 1 ting blev ikke tilføjet",
            OpenListNotice.ItemsNotAddedTo(6, "Indkøb"),
            "Indkøb er fuld: 6 ting blev ikke tilføjet",
        )

    private fun counted(
        list: String,
        one: String,
        many: String,
    ) {
        var notice by mutableStateOf(HomeNotice(OpenListNotice.MoreItemsRemoved(1, list)) {})
        compose.setContent { TallyTheme(false) { HomeScreenNoOps(notice = notice) } }
        said(one)
        notice = HomeNotice(OpenListNotice.MoreItemsRemoved(12, list)) {}
        said(many)
    }

    // trace: M2-370 SYNC-02.3
    @Test
    @Config(qualifiers = "en")
    fun moreRemovedItemsAreCountedInEnglish() =
        counted("Groceries", "1 more item was removed from Groceries", "12 more items were removed from Groceries")

    // trace: M2-370 SYNC-02.3
    @Test
    @Config(qualifiers = "da")
    fun moreRemovedItemsAreCountedInDanish() =
        counted("Indkøb", "1 anden ting er fjernet fra Indkøb", "12 andre ting er fjernet fra Indkøb")

    @Test
    @Config(qualifiers = "en")
    fun aRefusedUndoIsToldInEnglish() {
        show(OpenListNotice.NotStepped(RefusedStep("Milk", redo = false)))
        said("Not undone: someone else changed “Milk”")
    }

    @Test
    @Config(qualifiers = "da")
    fun aRefusedRedoIsToldInDanish() {
        show(OpenListNotice.NotStepped(RefusedStep("Mælk", redo = true)))
        said("Ikke gentaget: en anden har ændret »Mælk«")
    }

    @Test
    @Config(qualifiers = "en")
    fun theLongestNamesAreToldInFull() {
        val item = "milk ".repeat(40).take(ListValidation.MAX_ITEM_NAME_CODE_POINTS)
        val list = "shop ".repeat(16).take(ListValidation.MAX_LIST_NAME_CODE_POINTS)
        show(OpenListNotice.ItemRemovedFrom(item, list))
        said("“$item” was removed from $list")
    }

    @Test
    @Config(qualifiers = "en")
    fun withoutANoticeThereIsNoMessage() {
        show(null)
        compose.onNodeWithText("This list is no longer available").assertDoesNotExist()
        shown shouldBe 0
    }
}
