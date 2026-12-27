package dk.bjarkebjarke.tally.openlist

import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListRename
import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.testing.FakeLists
import dk.bjarkebjarke.tally.testing.FakeSessionState
import dk.bjarkebjarke.tally.testing.shown
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.time.Instant

// trace: M2-30.2 LIST-03.1 LIST-03.2

/** M2-30.2 (LIST-03): the rename dialog's state and what it writes, with a fake. */
@OptIn(ExperimentalCoroutinesApi::class)
class RenameListViewModelTest {
    private val lists =
        FakeLists("sam").apply {
            seed(TallyList("l1", ListKind.PLAIN, "Games", "sam", null, Instant.EPOCH, Instant.EPOCH, 0, 0))
        }

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun model() = RenameListViewModel(lists, FakeSessionState(), SavedStateHandle())

    private suspend fun name() =
        lists
            .shown()
            .single()
            .name

    @Test
    fun theDialogIsClosedUntilOpened() {
        model().uiState.value shouldBe null
    }

    @Test
    fun opensWithTheCurrentName() {
        val model = model().apply { open("l1", "Games") }
        model.uiState.value shouldBe RenameDraft("Games", null)
    }

    @Test
    fun anOpenDialogKeepsWhatWasTyped() {
        val model = model().apply { open("l1", "Games") }
        model.nameChanged("Board")
        model.open("l1", "Games")
        model.uiState.value shouldBe RenameDraft("Board", null)
    }

    @Test
    fun renamesWithTheTrimmedNameAndCloses() =
        runTest {
            val model = model().apply { open("l1", "Games") }
            model.nameChanged("  Board games \n")
            model.rename()
            name() shouldBe "Board games"
            model.uiState.value shouldBe null
        }

    // trace: M2-372 SYNC-01.5
    @Test
    fun aNameThatCouldNotBeSavedClosesTheDialogSoTheMessageBehindItShows() =
        runTest {
            val refusing =
                object : Lists by lists {
                    override suspend fun rename(
                        listId: String,
                        name: String,
                    ) = ListRename.NoRoom
                }
            val model =
                RenameListViewModel(
                    refusing,
                    FakeSessionState(),
                    SavedStateHandle(),
                ).apply { open("l1", "Games") }
            model.nameChanged("Board games")
            model.rename()
            model.uiState.value shouldBe null
            name() shouldBe "Games"
        }

    @Test
    fun anEmptyNameKeepsTheOldNameAndShowsTheFieldError() =
        runTest {
            val model = model().apply { open("l1", "Games") }
            model.nameChanged("   ")
            model.rename()
            model.uiState.value shouldBe RenameDraft("   ", NameError.Empty)
            name() shouldBe "Games"
        }

    @Test
    fun aNameOver80CharactersKeepsTheOldName() =
        runTest {
            val model = model().apply { open("l1", "Games") }
            model.nameChanged("x".repeat(81))
            model.rename()
            model.uiState.value?.error shouldBe NameError.TooLong
            name() shouldBe "Games"
        }

    @Test
    fun typingClearsTheFieldError() {
        val model = model().apply { open("l1", "Games") }
        model.nameChanged("")
        model.rename()
        model.nameChanged("G")
        model.uiState.value shouldBe RenameDraft("G", null)
    }

    @Test
    fun cancelChangesNothingAndTheNextOpeningStartsFromTheName() =
        runTest {
            val model = model().apply { open("l1", "Games") }
            model.nameChanged("Board")
            model.cancel()
            model.uiState.value shouldBe null
            name() shouldBe "Games"
            model.open("l1", "Games")
            model.uiState.value shouldBe RenameDraft("Games", null)
        }

    @Test
    fun renameWhileClosedChangesNothing() =
        runTest {
            model().rename()
            name() shouldBe "Games"
        }

    @Test
    fun aListThatIsNotVisibleLeavesTheDialogOpen() =
        runTest {
            val model = model().apply { open("gone", "X") }
            model.nameChanged("Y")
            model.rename()
            model.uiState.value shouldBe RenameDraft("Y", null)
        }

    @Test
    fun openingAnotherListDropsTheEarlierDraft() {
        val model = model().apply { open("l1", "Games") }
        model.nameChanged("Board")
        model.open("l2", "Films")
        model.uiState.value shouldBe RenameDraft("Films", null)
    }

    @Test
    fun theDraftBelongsToTheListItWasOpenedFor() {
        val model = model().apply { open("l1", "Games") }
        model.isFor("l1") shouldBe true
        model.isFor("l2") shouldBe false
    }

    @Test
    fun aRenameAfterOpeningAnotherListTargetsThatList() =
        runTest {
            lists.seed(TallyList("l2", ListKind.PLAIN, "Films", "sam", null, Instant.EPOCH, Instant.EPOCH, 0, 0))
            val model = model().apply { open("l1", "Games") }
            model.open("l2", "Films")
            model.nameChanged("Movies")
            model.rename()
            lists.shown().associate { it.id to it.name } shouldBe mapOf("l1" to "Games", "l2" to "Movies")
        }
}
