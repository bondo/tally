package dk.bjarkebjarke.tally.openlist

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.OpenListScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ListKind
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

// trace: M2-180.4

/** M2-180.4 (ADR 0005): the dialogs end when their list's route leaves, but not on a configuration change. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class ListDialogsEndTest {
    @get:Rule
    val compose = createComposeRule()

    private val lists =
        FakeLists("sam", "h1").apply {
            seed(TallyList("l1", ListKind.PLAIN, "Games", "sam", null, Instant.EPOCH, Instant.EPOCH, 2, 0))
        }

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private val rename = RenameListViewModel(lists, FakeSessionState(), SavedStateHandle())
    private val delete =
        DeleteListViewModel(lists, FakeConnectivity(online = false), TestScope(UnconfinedTestDispatcher()))
    private val share = ShareListViewModel(lists, FakeConnectivity(online = false), FakeSessionState())

    private var shown by mutableStateOf(true)
    private var changing = false

    private fun show() {
        val snackbar = SnackbarHostState()
        compose.setContent {
            if (shown) {
                RenameListRoute(rename, "l1") { changing }
                DeleteListRoute(delete, "l1", snackbar, changingConfigurations = { changing }) {}
                ShareListRoute(share, "l1", snackbar) { changing }
            }
        }
    }

    private fun leaveAndReturn() {
        shown = false
        compose.waitForIdle()
        shown = true
        compose.waitForIdle()
    }

    private fun openAll() {
        rename.open("l1", "Games")
        delete.open("l1", "Games", 2)
        share.open("l1", ShareKind.Share, "Home")
    }

    @Test
    fun theDialogsCloseWhenTheirListCloses() {
        openAll()
        show()
        leaveAndReturn()
        rename.uiState.value shouldBe null
        delete.uiState.value shouldBe null
        share.uiState.value shouldBe ShareUiState()
    }

    @Test
    fun aConfigurationChangeKeepsTheDialogs() {
        openAll()
        changing = true
        show()
        leaveAndReturn()
        rename.uiState.value shouldBe RenameDraft("Games", null)
        delete.uiState.value shouldBe DeleteAsk("Games", 2)
        share.uiState.value shouldBe ShareUiState(ShareAsk(ShareKind.Share, "Home"))
    }

    @Test
    fun closingAListLeavesAnotherListsDialogsAlone() {
        rename.open("l2", "Films")
        delete.open("l2", "Films", 1)
        share.open("l2", ShareKind.Share, "Home")
        show()
        leaveAndReturn()
        rename.uiState.value shouldBe RenameDraft("Films", null)
        delete.uiState.value shouldBe DeleteAsk("Films", 1)
        share.uiState.value shouldBe ShareUiState(ShareAsk(ShareKind.Share, "Home"))
    }

    // trace: M2-330 LIST-04.3
    @Test
    fun aDeleteMessageOfOneListDoesNotShowOnAnotherThatIsAlreadyThere() {
        delete.open("l1", "Games", 2, shared = true)
        delete.confirm() // offline
        compose.setContent {
            val snackbar = SnackbarHostState()
            TallyTheme(false) {
                OpenListScreenNoOps(OpenListUiState.Loading, snackbar = snackbar)
                DeleteListRoute(delete, "l2", snackbar) {}
            }
        }
        compose.onNodeWithText("This needs a connection").assertDoesNotExist()
        delete.ended.value shouldBe DeleteEnded("l1", DeleteEnd.NeedsConnection)
    }

    @Test
    fun aMessageOfOneListDoesNotShowOnAnotherThatIsAlreadyThere() {
        share.open("l1", ShareKind.Share, "Home")
        share.confirm() // offline: a message for l1, while l1's route is still leaving and l2's is there
        compose.setContent {
            val snackbar = SnackbarHostState()
            TallyTheme(false) {
                OpenListScreenNoOps(OpenListUiState.Loading, snackbar = snackbar)
                ShareListRoute(share, "l2", snackbar)
            }
        }
        compose.onNodeWithText("This needs a connection").assertDoesNotExist()
        share.uiState.value.message shouldBe ShareMessage.NeedsConnection
    }
}
