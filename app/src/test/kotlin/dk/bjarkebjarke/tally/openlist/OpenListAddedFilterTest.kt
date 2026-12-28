package dk.bjarkebjarke.tally.openlist

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.itemsheet.ItemSheetViewModel
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeItems
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

// trace: M2-329 ITEM-01.1 ITEM-05.6 ITEM-05.9

/** M2-329 (ITEM-05.9): an item added while the filter would hide it turns the filter off. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class OpenListAddedFilterTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val items = FakeItems("sam")
    private val opened = FakeLastOpenedStore()
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }
    private val model = OpenListViewModel(items, opened, me, FakeHouseholdDetails()) { 9_000L }
    private val sheet = ItemSheetViewModel(items, { 9_000L }, SavedStateHandle())

    /** Adds "Bread", with "I have it" ticked if [have], to a list opened under [filter]; the filter stored after. */
    private fun add(
        filter: ItemFilter,
        have: Boolean,
        count: Int = 1,
    ): ItemFilter {
        val list = TallyList("l1", ListKind.PLAIN, "Shopping", "sam", null, Instant.EPOCH, Instant.EPOCH, count, 0)
        val milk = ListItem("1", "Milk", false, null, null, "sam", Instant.EPOCH, Instant.EPOCH, "sam")
        items.seed(list, listOf(milk))
        runBlocking { opened.saveFilter("l1", filter) }
        compose.setContent {
            TallyTheme(false) {
                OpenListRoute(model, "l1", sheet, onBack = {}, onRename = {}, onDelete = {
                    _,
                    _,
                    ->
                }, onShare = { _, _ -> })
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Add item").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Name").performTextInput("Bread")
        if (have) compose.onNode(isToggleable() and hasText("I have it")).performClick()
        compose.onNodeWithText("Add").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Done").performClick()
        compose.waitForIdle()
        return runBlocking { opened.filter("l1") }
    }

    @Test
    fun underHaveAnUntickedItemTurnsTheFilterOff() {
        add(ItemFilter.HAVE, have = false) shouldBe ItemFilter.ALL
        compose.onNodeWithText("Bread").assertIsDisplayed()
        compose.onNodeWithText("Milk").assertIsDisplayed()
    }

    @Test
    fun underMissingATickedItemTurnsTheFilterOff() {
        add(ItemFilter.MISSING, have = true) shouldBe ItemFilter.ALL
        compose.onNodeWithText("Bread").assertIsDisplayed()
    }

    @Test
    fun underHaveATickedItemLeavesTheFilterOn() {
        add(ItemFilter.HAVE, have = true) shouldBe ItemFilter.HAVE
        compose.onNodeWithText("Bread").assertIsDisplayed()
        compose.onNodeWithText("Milk").assertDoesNotExist()
    }

    @Test
    fun underMissingAnUntickedItemLeavesTheFilterOn() {
        add(ItemFilter.MISSING, have = false) shouldBe ItemFilter.MISSING
        compose.onNodeWithText("Bread").assertIsDisplayed()
    }

    @Test
    fun aFullListKeepsItsFilter() {
        add(ItemFilter.HAVE, have = false, count = 2_000) shouldBe ItemFilter.HAVE
    }

    /** A sheet restored after the process died can add before the list is read: nothing collects the state here. */
    @Test
    fun anAddBeforeTheListIsReadTurnsTheStoredFilterOff() {
        runBlocking { opened.saveFilter("l1", ItemFilter.HAVE) }
        model.open("l1")
        model.showAdded("l1", false)
        compose.waitForIdle()
        runBlocking { opened.filter("l1") } shouldBe ItemFilter.ALL
    }

    @Test
    fun anAddThatAnswersOverAnotherListLeavesBothFilters() {
        runBlocking {
            opened.saveFilter("l1", ItemFilter.HAVE)
            opened.saveFilter("l2", ItemFilter.HAVE)
        }
        model.open("l2")
        model.showAdded("l1", false)
        compose.waitForIdle()
        runBlocking { opened.filter("l1") to opened.filter("l2") } shouldBe (ItemFilter.HAVE to ItemFilter.HAVE)
    }
}
