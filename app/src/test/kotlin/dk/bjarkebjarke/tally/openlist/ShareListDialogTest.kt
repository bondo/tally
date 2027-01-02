package dk.bjarkebjarke.tally.openlist

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dk.bjarkebjarke.tally.OpenListScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeLists
import dk.bjarkebjarke.tally.testing.FakeSessionState
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

// trace: M2-34 VIS-02.1 VIS-02.3 VIS-04.1 VIS-04.2 SYNC-03.1
// trace: M2-335.1
// trace: M2-335.1.1 SYNC-03.1

/** M2-34 (wireframes 10, 12, 33): the menu's Share and Stop sharing entries, the confirmations, the offline message. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ShareListDialogTest {
    @get:Rule
    val compose = createComposeRule()

    private val asked = mutableListOf<Pair<ShareKind, String>>()

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun menu(
        sharing: Sharing,
        mine: Boolean,
        household: String?,
        description: String = "List menu",
        onShare: ((ShareKind, String) -> Unit)? = { kind, home -> asked += kind to home },
    ) {
        compose.setContent {
            TallyTheme(false) {
                OpenListScreenNoOps(
                    OpenListUiState.Loaded(
                        "Board games",
                        ListKind.PLAIN,
                        Progress(2, 30),
                        sharing,
                        emptyList(),
                        filter = ItemFilter.ALL,
                        empty = false,
                        mine = mine,
                        household = household,
                    ),
                    onShare = onShare,
                )
            }
        }
        compose.onNodeWithContentDescription(description).performClick()
    }

    @Test
    @Config(qualifiers = "en")
    fun inNoHouseholdShareIsDisabledWithTheReason() {
        menu(Sharing.Private, mine = true, household = null)
        compose.onNodeWithText("Share with household").assertIsNotEnabled()
        compose.onNodeWithText("You need a household to share").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "da")
    fun theDisabledShareIsInDanish() {
        menu(Sharing.Private, mine = true, household = null, description = "Listemenu")
        compose.onNodeWithText("Del med husstanden").assertIsNotEnabled()
        compose.onNodeWithText("Du skal være i en husstand for at dele").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun inAHouseholdShareAsksWithTheHouseholdName() {
        menu(Sharing.Private, mine = true, household = "Home")
        compose.onNodeWithText("Stop sharing").assertDoesNotExist()
        compose.onNodeWithText("Share with household").performClick()
        asked shouldBe listOf(ShareKind.Share to "Home")
    }

    @Test
    @Config(qualifiers = "en")
    fun theCreatorOfASharedListCanStopSharingNotShareAgain() {
        menu(Sharing.Shared(null), mine = true, household = "Home")
        compose.onNodeWithText("Share with household").assertDoesNotExist()
        compose.onNodeWithText("Stop sharing").performClick()
        asked shouldBe listOf(ShareKind.Stop to "Home")
    }

    /** One at a time, so that a slow one is not sent again, nor its opposite (M2-335.1). */
    @Test
    @Config(qualifiers = "en")
    fun shareIsOffWhileAChangeOfTheListIsOnItsWay() {
        menu(Sharing.Private, mine = true, household = "Home", onShare = null)
        compose.onNodeWithText("Share with household").assertIsNotEnabled()
        compose.onNodeWithText("You need a household to share").assertDoesNotExist()
        compose.onNodeWithText("Rename list").assertIsEnabled()
    }

    @Test
    @Config(qualifiers = "en")
    fun someoneElsesSharedListOffersNeitherEntry() {
        menu(Sharing.Shared("Anna"), mine = false, household = "Home")
        compose.onNodeWithText("Delete list").assertIsDisplayed()
        compose.onNodeWithText("Stop sharing").assertDoesNotExist()
        compose.onNodeWithText("Share with household").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en")
    fun theShareConfirmationNamesTheHousehold() {
        var confirms = 0
        var cancels = 0
        compose.setContent {
            TallyTheme(false) { ShareListDialog(ShareAsk(ShareKind.Share, "Home"), { confirms++ }, { cancels++ }) }
        }
        compose.onNodeWithText("Share with Home?").assertIsDisplayed()
        compose.onNodeWithText("Only you can stop sharing it.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        (cancels to confirms) shouldBe (1 to 0)
        compose.onNodeWithText("Share").performClick()
        confirms shouldBe 1
    }

    @Test
    @Config(qualifiers = "da")
    fun theStopConfirmationIsInDanish() {
        compose.setContent { TallyTheme(false) { ShareListDialog(ShareAsk(ShareKind.Stop, "Home"), {}, {}) } }
        compose.onNodeWithText("Stop deling?").assertIsDisplayed()
        compose.onNodeWithText("Annuller").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun offlineConfirmChangesNothingAndTheOpenListsOwnHostSaysItNeedsAConnection() {
        val lists =
            FakeLists("sam", "h1").apply {
                seed(TallyList("l1", ListKind.PLAIN, "Games", "sam", null, Instant.EPOCH, Instant.EPOCH, 2, 0))
            }
        val model = model(lists, online = false)
        model.open("l1", ShareKind.Share, "Home")
        val snackbar = SnackbarHostState()
        compose.setContent {
            TallyTheme(false) {
                OpenListScreenNoOps(OpenListUiState.Loading, snackbar = snackbar)
                ShareListRoute(model, "l1", snackbar)
            }
        }
        compose.onNodeWithText("Share").performClick()
        compose.onNodeWithText("This needs a connection").assertIsDisplayed()
        lists.all.single().sharedWith shouldBe null
    }

    @Test
    @Config(qualifiers = "en")
    fun aMessageCutShortByLeavingTheListDoesNotComeBackOnTheNext() {
        val model = model(FakeLists("sam", "h1"), online = false)
        model.open("l1", ShareKind.Share, "Home")
        val snackbar = SnackbarHostState()
        var shown by mutableStateOf(true)
        compose.setContent {
            TallyTheme(false) {
                if (shown) {
                    OpenListScreenNoOps(OpenListUiState.Loading, snackbar = snackbar)
                    ShareListRoute(model, "l1", snackbar)
                }
            }
        }
        compose.onNodeWithText("Share").performClick()
        compose.onNodeWithText("This needs a connection").assertIsDisplayed()
        shown = false // the list is left while the snackbar shows
        compose.waitForIdle()
        model.uiState.value.needsConnection shouldBe false
    }

    /** The failure of the list "l1", which is not there, on its own screen: a message on it alone (M2-335.1). */
    @Test
    @Config(qualifiers = "en")
    fun aFailureIsToldOnItsOwnListOnlyAndIsForTheHomeWhenThatWasLeftBeforeItsEnd() {
        val model = model(FakeLists("sam", "h1"), online = true)
        val snackbar = SnackbarHostState()
        var shown by mutableStateOf("l1")
        compose.setContent {
            TallyTheme(false) {
                OpenListScreenNoOps(OpenListUiState.Loading, snackbar = snackbar)
                key(shown) {
                    ShareListRoute(model, shown, snackbar)
                    SharingFailedMessage(model, shown, Sharing.Private, over = false, snackbar)
                }
            }
        }
        compose.waitForIdle()
        model.open("l1", ShareKind.Share, "Home")
        compose.onNodeWithText("Share").performClick()
        compose.onNodeWithText(FAILED).assertIsDisplayed()
        shown = "l2"
        compose.waitForIdle()
        compose.onNodeWithText(FAILED).assertDoesNotExist()
        model.failedAway.value.map { it.listId } shouldBe listOf("l1")
        shown = "l1"
        compose.waitForIdle()
        compose.onNodeWithText(FAILED).assertIsDisplayed()
        compose.mainClock.advanceTimeBy(SHOWN_MS)
        compose.onNodeWithText(FAILED).assertDoesNotExist()
        model.changing.value.failed shouldBe emptyList()
    }

    /** A share of "l1" that failed, on its screen as [now] and [over] have it. */
    private fun failedShare(
        now: () -> Sharing?,
        over: () -> Boolean,
    ): ShareListViewModel {
        val model = model(FakeLists("sam", "h1"), online = true)
        val snackbar = SnackbarHostState()
        compose.setContent {
            TallyTheme(false) {
                OpenListScreenNoOps(OpenListUiState.Loading, snackbar = snackbar)
                ShareListRoute(model, "l1", snackbar)
                SharingFailedMessage(model, "l1", now(), over(), snackbar)
            }
        }
        compose.waitForIdle()
        model.open("l1", ShareKind.Share, "Home")
        compose.onNodeWithText("Share").performClick()
        compose.mainClock.advanceTimeBy(SHOWN_MS)
        return model
    }

    @Test
    @Config(qualifiers = "en")
    fun aFailureWaitsTillItsListIsReadAndNothingIsOverIt() {
        var now by mutableStateOf<Sharing?>(null)
        var over by mutableStateOf(false)
        val model = failedShare({ now }, { over })
        compose.onNodeWithText(FAILED).assertDoesNotExist()
        over = true
        now = Sharing.Private
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(SHOWN_MS)
        compose.onNodeWithText(FAILED).assertDoesNotExist()
        over = false
        compose.onNodeWithText(FAILED).assertIsDisplayed()
        over = true // cut off: it is said again
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(SHOWN_MS)
        compose.onNodeWithText(FAILED).assertDoesNotExist()
        model.changing.value.failed.size shouldBe 1
        over = false
        compose.onNodeWithText(FAILED).assertIsDisplayed()
        compose.mainClock.advanceTimeBy(SHOWN_MS)
        model.changing.value.failed shouldBe emptyList()
    }

    /** #1885: also while a sheet is over it, so that the home does not say it either. */
    @Test
    @Config(qualifiers = "en")
    fun aFailureOfAListThatIsAsAskedIsOverWithoutAMessage() {
        var now by mutableStateOf<Sharing?>(null)
        val model = failedShare({ now }, { true })
        model.changing.value.failed.size shouldBe 1
        now = Sharing.Shared(null)
        compose.onNodeWithText(FAILED).assertDoesNotExist()
        model.changing.value.failed shouldBe emptyList()
    }

    private fun model(
        lists: FakeLists,
        online: Boolean,
    ): ShareListViewModel {
        val changes = SharingChanges(lists, FakeSessionState(), TestScope(UnconfinedTestDispatcher()))
        return ShareListViewModel(changes, FakeConnectivity(online), FakeSessionState())
    }

    private companion object {
        const val FAILED = "Could not change sharing. Try again."
        const val SHOWN_MS = 10_000L // longer than a short snackbar
    }

    @Test
    @Config(qualifiers = "en")
    fun aBlankHouseholdNameStillGivesAReadableTitle() {
        compose.setContent { TallyTheme(false) { ShareListDialog(ShareAsk(ShareKind.Share, ""), {}, {}) } }
        compose.onNodeWithText("Share with your household?").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "da")
    fun aBlankHouseholdNameStillGivesAReadableDanishTitle() {
        compose.setContent { TallyTheme(false) { ShareListDialog(ShareAsk(ShareKind.Share, ""), {}, {}) } }
        compose.onNodeWithText("Del med husstanden?").assertIsDisplayed()
    }
}
