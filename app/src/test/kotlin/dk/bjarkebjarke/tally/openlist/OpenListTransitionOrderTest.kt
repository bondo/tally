package dk.bjarkebjarke.tally.openlist

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.framestep.stepFrames
import dk.bjarkebjarke.tally.itemsheet.ItemSheetViewModel
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeItems
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

// trace: M2-92 ITEM-05.1

private fun item(
    id: String,
    name: String,
) = ListItem(id, name, false, null, null, "sam", Instant.ofEpochSecond(1), Instant.EPOCH, "sam")

/**
 * M2-92 (bug #956): the open list keeps the order it was first shown in until the open transition has finished.
 * M2-94.6: stepped frame by frame on the M2-94.1 helper; only the order is held (OrderHold), so a renamed item shows at
 * once, an added item shows last and a removed item leaves at once.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class OpenListTransitionOrderTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val items = FakeItems("sam")
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }
    private val model =
        OpenListViewModel(items, FakeLastOpenedStore(), me, FakeHouseholdDetails(), offTheCallersThread()) { 9_000L }
    private val sheet = ItemSheetViewModel(items, { 9_000L }, SavedStateHandle())
    private var running by mutableStateOf(true)

    private val list = TallyList("l1", ListKind.PLAIN, "Indkøb", "sam", null, Instant.EPOCH, Instant.EPOCH, 0, 0)

    private fun show() =
        compose.setContent {
            TallyTheme(
                false,
            ) { OpenListRoute(model, "l1", sheet, {}, {}, { _, _ -> }, { _, _ -> }, transitionRunning = running) }
        }

    private fun top(name: String) = compose.onNodeWithText(name).getBoundsInRoot().top

    private val names = listOf("Milk", "Zebra", "Zulu", "Apple", "Milk 2")

    /** The item names on screen from top to bottom. */
    private fun order(): String =
        names
            .filter { compose.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() }
            .sortedBy { top(it) }
            .joinToString()

    /** Steps [frames] frames of a running transition, calling [each] before each, then ends it and steps once more. */
    private fun stepTransition(
        frames: Int,
        each: (frame: Int) -> Unit,
    ): List<String> {
        items.seed(list, listOf(item("1", "Milk"), item("2", "Zebra")))
        show()
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        var frame = 0
        val samples =
            compose.mainClock.stepFrames(max = frames, read = {
                each(frame++)
                order()
            }, until = { frame > frames })
        return samples.values
    }

    @Test
    fun everyFrameOfTheTransitionKeepsTheFirstOrderAndTheServersOrderShowsAfterIt() {
        val seen =
            stepTransition(FRAMES) { frame ->
                if (frame == 2) items.seed(list, listOf(item("1", "Zulu"), item("2", "Zebra"))) // sorts after Zebra
            }
        seen.toSet() shouldBe setOf("Milk, Zebra", "Zulu, Zebra") // the name at once, never the order
        seen.first() shouldBe "Milk, Zebra"
        seen.last() shouldBe "Zulu, Zebra"
        running = false
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        order() shouldBe "Zebra, Zulu"
    }

    @Test
    fun aRenamedItemShowsAtOnceInItsPlaceWhileTheTransitionRuns() {
        val seen =
            stepTransition(FRAMES) { frame ->
                if (frame == 2) items.seed(list, listOf(item("2", "Zebra"), item("1", "Milk 2")))
            }
        seen.last() shouldBe "Milk 2, Zebra"
        seen.first() shouldBe "Milk, Zebra"
    }

    @Test
    fun anItemAddedDuringTheTransitionShowsLastAndARemovedOneLeavesAtOnce() {
        val seen =
            stepTransition(FRAMES) { frame ->
                if (frame == 2) items.seed(list, listOf(item("3", "Apple"), item("2", "Zebra")))
            }
        seen.last() shouldBe "Zebra, Apple"
    }

    @Test
    fun aLaterOrderWaitsForTheTransitionAndShowsOnceAfterIt() {
        items.seed(list, listOf(item("1", "Milk"), item("2", "Zebra")))
        show()
        compose.waitForIdle()
        (top("Milk") < top("Zebra")) shouldBe true
        items.seed(list, listOf(item("1", "Zulu"), item("2", "Zebra"))) // the server's snapshot re-orders
        compose.waitForIdle()
        (top("Zulu") < top("Zebra")) shouldBe true // still the first order, with the new name
        running = false
        compose.waitForIdle()
        (top("Zebra") < top("Zulu")) shouldBe true
    }

    @Test
    fun aChangeAfterTheTransitionShowsAtOnce() {
        items.seed(list, listOf(item("1", "Milk"), item("2", "Zebra")))
        show()
        compose.waitForIdle()
        running = false
        compose.waitForIdle()
        items.seed(list, listOf(item("1", "Zulu"), item("2", "Zebra")))
        compose.waitForIdle()
        (top("Zebra") < top("Zulu")) shouldBe true
    }

    @Test
    fun anItemAddedAndOneRemovedDuringTheTransitionAreRightAfterIt() {
        items.seed(list, listOf(item("1", "Milk"), item("2", "Zebra")))
        show()
        compose.waitForIdle()
        items.seed(list, listOf(item("2", "Zebra"), item("3", "Apple")))
        compose.waitForIdle()
        compose.onNodeWithText("Milk").assertDoesNotExist() // a removed item leaves at once
        (top("Zebra") < top("Apple")) shouldBe true // an added item shows last
        running = false
        compose.waitForIdle()
        (top("Apple") < top("Zebra")) shouldBe true // then the server's order
    }

    @Test
    fun aListGoneDuringTheTransitionIsLeftAtOnce() {
        var backs = 0
        items.seed(list, listOf(item("1", "Milk")))
        compose.setContent {
            TallyTheme(false) {
                OpenListRoute(
                    model,
                    "l1",
                    sheet,
                    { backs++ },
                    {},
                    { _, _ -> },
                    { _, _ -> },
                    transitionRunning = running,
                )
            }
        }
        compose.waitForIdle()
        items.seed(list.copy(deleting = true))
        compose.waitForIdle()
        backs shouldBe 1
    }

    private companion object {
        const val FRAMES = 6
    }
}
