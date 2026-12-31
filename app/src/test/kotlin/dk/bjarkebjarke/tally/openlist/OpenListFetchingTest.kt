package dk.bjarkebjarke.tally.openlist

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.Items
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.itemsheet.ItemSheetViewModel
import dk.bjarkebjarke.tally.testing.FakeArchivedLists
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeItems
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

// trace: M2-384.1 ITEM-05.11

/** The open list says that its items are being fetched, from one second after it was opened until they show. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class OpenListFetchingTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val items = FakeItems("sam")

    /** Nothing at all is read ([OpenListUiState.Loading]); otherwise a list on its way is not on the phone. */
    private var silent = false

    /** The lists whose items are still on their way. */
    private val onTheirWay = MutableStateFlow(setOf("l1", "l2"))
    private val slow =
        object : Items by items {
            override fun open(listId: String) =
                if (silent) {
                    emptyFlow()
                } else {
                    onTheirWay.flatMapLatest { if (listId in it) flowOf(OpenList.Loading) else items.open(listId) }
                }
        }
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }
    private val work = OpenListWork(archive = FakeArchivedLists())
    private val model = OpenListViewModel(slow, FakeLastOpenedStore(), me, FakeHouseholdDetails(), work) { 9_000L }
    private val sheet = ItemSheetViewModel(slow, { 9_000L }, SavedStateHandle())

    private var id by mutableStateOf("l1")
    private var banner by mutableStateOf(BannerState.None)

    /** Whether a screen that is taken down is made anew for a rotation and the like, or was left. */
    private var turning = false
    private var onScreen by mutableStateOf(true)

    private fun open() {
        items.seed(TallyList("l1", ListKind.PLAIN, "Groceries", "sam", null, Instant.EPOCH, Instant.EPOCH, 0, 0))
        compose.mainClock.autoAdvance = false
        compose.setContent {
            // as the back stack does: what the screen saved is there again when it comes back
            val saved = rememberSaveableStateHolder()
            TallyTheme(false) {
                if (onScreen) {
                    saved.SaveableStateProvider("list") {
                        OpenListRoute(model, id, sheet, onBack = {}, onRename = {}, onDelete = { _, _ -> }, onShare = {
                            _,
                            _,
                            ->
                        }, banner = banner, changingConfigurations = { turning })
                    }
                }
            }
        }
        settle()
    }

    /** Lets what changed be drawn, with hardly any of the second passing. */
    private fun settle() =
        repeat(FRAMES) {
            compose.waitForIdle() // the test's own writes are seen; the clock stands
            compose.mainClock.advanceTimeByFrame()
        }

    private fun pass(millis: Long) {
        compose.mainClock.advanceTimeBy(millis)
        settle()
    }

    private fun read(listId: String) {
        onTheirWay.value -= listId
        settle()
    }

    /** Takes the screen down and puts it up again, over the same model. */
    private fun makeTheScreenAnew() {
        onScreen = false
        settle()
        says().assertDoesNotExist()
        onScreen = true
        settle()
    }

    private fun says() = compose.onNodeWithText(FETCHING)

    @Test
    fun nothingIsSaidInTheFirstSecond() {
        open()
        says().assertDoesNotExist()
        pass(BEFORE)
        says().assertDoesNotExist()
    }

    @Test
    fun afterASecondItIsSaidAndReadOutOfAListNotOnThePhone() {
        open()
        pass(SECOND)
        says().assertIsDisplayed().assert(politely)
    }

    @Test
    fun afterASecondItIsSaidWhileNothingAtAllIsRead() {
        silent = true
        open()
        pass(SECOND)
        says().assertIsDisplayed()
    }

    @Test
    fun itemsThatComeJustBeforeTheSecondAreNeverAnnounced() {
        open()
        pass(BEFORE)
        read("l1")
        pass(SECOND)
        says().assertDoesNotExist()
    }

    @Test
    fun theTextGoesWhenTheItemsShow() {
        open()
        pass(SECOND)
        read("l1")
        says().assertDoesNotExist()
    }

    @Test
    fun offlineTheTextThatExistsIsSaidInstead() {
        banner = BannerState.Offline
        open()
        pass(SECOND)
        says().assertDoesNotExist()
        compose.onNodeWithText(NOT_ON_PHONE, substring = true).assertIsDisplayed()
    }

    @Test
    fun offlineWithNothingReadItIsNotSaidEither() {
        silent = true
        banner = BannerState.Offline
        open()
        pass(SECOND)
        says().assertDoesNotExist()
    }

    @Test
    fun aListThatIsBeingLeftSaysNothing() {
        var state by mutableStateOf<OpenListUiState>(OpenListUiState.Gone)
        compose.setContent { TallyTheme(false) { NotShownYet(state, BannerState.None, 0.dp, fetching = true) } }
        says().assertDoesNotExist()
        state = OpenListUiState.Archived
        compose.waitForIdle()
        says().assertDoesNotExist()
        state = OpenListUiState.Loading
        compose.waitForIdle()
        says().assertIsDisplayed()
    }

    @Test
    fun aClosedListLeavesNoFinishedSecondBehind() {
        open()
        pass(SECOND)
        check(model.fetchingWait.over) { "the second is not over" }
        compose.runOnUiThread { model.close() }
        check(!model.fetchingWait.over) { "the next open would start with the text" }
    }

    @Test
    fun aConnectionLostTakesTheTextAwayAndOneBackBringsItAtOnce() {
        open()
        pass(SECOND)
        banner = BannerState.Offline
        settle()
        says().assertDoesNotExist()
        banner = BannerState.None
        settle()
        says().assertIsDisplayed()
    }

    @Test
    fun aConnectionBackInTheFirstSecondDoesNotBringItEarly() {
        banner = BannerState.Offline
        open()
        banner = BannerState.None
        settle()
        says().assertDoesNotExist()
        pass(SECOND)
        says().assertIsDisplayed()
    }

    @Test
    fun changesWaitingToBeSentDoNotTakeItAway() {
        banner = BannerState.Waiting
        open()
        pass(SECOND)
        says().assertIsDisplayed()
    }

    @Test
    fun anotherListOpenedGetsItsOwnSecond() {
        open()
        pass(SECOND)
        id = "l2"
        settle()
        says().assertDoesNotExist()
        pass(SECOND)
        says().assertIsDisplayed()
    }

    @Test
    fun aRotationAfterTheSecondKeepsTheText() {
        open()
        pass(SECOND)
        turning = true
        makeTheScreenAnew()
        says().assertIsDisplayed()
    }

    // The list is left and opened again over the same model, as after an invite opened over it
    @Test
    fun aListOpenedAnewGetsItsSecondAgain() {
        open()
        pass(SECOND)
        makeTheScreenAnew()
        says().assertDoesNotExist()
        pass(SECOND)
        says().assertIsDisplayed()
    }

    private val politely = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

    private companion object {
        const val FETCHING = "Fetching the items…"
        const val NOT_ON_PHONE = "are not on this phone yet"
        const val FRAMES = 4
        const val BEFORE = 800L
        const val SECOND = 1_000L
    }
}
