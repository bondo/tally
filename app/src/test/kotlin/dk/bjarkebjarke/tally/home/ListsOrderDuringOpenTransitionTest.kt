package dk.bjarkebjarke.tally.home

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dk.bjarkebjarke.tally.TallyAppNoOps
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.framestep.FrameSamples
import dk.bjarkebjarke.tally.framestep.stepFrames
import dk.bjarkebjarke.tally.start.StartUiState
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-92 LIST-01.1

private fun row(
    id: String,
    name: String,
) = ListRow(id, name, Progress(1, 2), Sharing.Private)

/**
 * M2-92 (bug #956): opening a list stamps its last-opened time, which moves it to the top of the Lists screen
 * (OQ-35); that screen, still drawn behind the opening list, keeps its order until the open transition has finished.
 * M2-94.3: stepped frame by frame on the M2-94.1 helper; only the order is held (OrderHold), so a renamed row shows at
 * once, an added row shows last and a removed row leaves at once.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class ListsOrderDuringOpenTransitionTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var lists by mutableStateOf(ListsUiState.Loaded(listOf(row("a", "Alpha"), row("b", "Bravo"))))

    private fun show() =
        compose.setContent {
            TallyAppNoOps(
                StartUiState.Ready(StartStep.Home),
                lists = lists,
                openList = { id, _, _ -> Text("Open list $id") },
            )
        }

    private fun top(name: String) = compose.onNodeWithText(name).getBoundsInRoot().top

    /** The names on the Lists screen from top to bottom, or null once the screen has left the composition. */
    private fun order(): String? {
        val names =
            listOf("Alpha", "Bravo", "Bravo renamed", "Charlie").filter {
                compose.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty()
            }
        return names.takeIf { it.isNotEmpty() }?.sortedBy { top(it) }?.joinToString()
    }

    /** Taps Bravo, then steps every frame of the open transition (until the Lists screen is gone), calling [each]. */
    private fun tapBravoAndStep(each: (frame: Int) -> Unit): FrameSamples<String?> {
        show()
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Bravo").performClick()
        var frame = 0
        val samples =
            compose.mainClock.stepFrames(max = FRAME_LIMIT, read = {
                each(frame++)
                order()
            }, until = {
                it ==
                    null
            })
        return FrameSamples(samples.values.dropLast(1))
    }

    @Test
    fun theListsKeepTheirOrderWhileTheOpenTransitionRunsAndAreReorderedWhenBackOnThem() {
        show()
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Bravo").performClick()
        compose.mainClock.advanceTimeByFrame()
        lists = ListsUiState.Loaded(listOf(row("b", "Bravo"), row("a", "Alpha"))) // Bravo was stamped as opened
        compose.mainClock.advanceTimeByFrame()
        (top("Alpha") < top("Bravo")) shouldBe true // still the order it was in when the list was tapped
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        (top("Bravo") < top("Alpha")) shouldBe true // Back shows the order after the stamp
    }

    @Test
    fun everyFrameOfTheOpenTransitionKeepsTheOrderTheListWasTappedIn() {
        val samples =
            tapBravoAndStep { frame ->
                if (frame == STAMP_FRAME) lists = ListsUiState.Loaded(listOf(row("b", "Bravo"), row("a", "Alpha")))
            }
        samples.values.size shouldBeGreaterThan STAMP_FRAME
        samples.assertNeverChanges()
        samples.values.first() shouldBe "Alpha, Bravo"
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        order() shouldBe "Bravo, Alpha"
    }

    @Test
    fun aListAddedDuringTheTransitionShowsLastAndARenamedRowShowsAtOnce() {
        val samples =
            tapBravoAndStep { frame ->
                if (frame == STAMP_FRAME) {
                    lists =
                        ListsUiState.Loaded(listOf(row("c", "Charlie"), row("b", "Bravo renamed"), row("a", "Alpha")))
                }
            }
        samples.values.last() shouldBe "Alpha, Bravo renamed, Charlie"
        samples.values.first() shouldBe "Alpha, Bravo"
    }

    @Test
    fun aListRemovedDuringTheTransitionLeavesAtOnce() {
        val samples =
            tapBravoAndStep { frame ->
                if (frame == STAMP_FRAME) lists = ListsUiState.Loaded(listOf(row("b", "Bravo")))
            }
        samples.values.last() shouldBe "Bravo"
    }

    @Test
    fun aChangeWithNoTransitionShowsAtOnce() {
        show()
        compose.waitForIdle()
        lists = ListsUiState.Loaded(listOf(row("b", "Bravo"), row("a", "Alpha")))
        compose.waitForIdle()
        (top("Bravo") < top("Alpha")) shouldBe true
    }

    private companion object {
        const val FRAME_LIMIT = 120
        const val STAMP_FRAME = 2
    }
}
