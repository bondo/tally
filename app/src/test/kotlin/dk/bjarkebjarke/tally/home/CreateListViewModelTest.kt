package dk.bjarkebjarke.tally.home

import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.testing.FakeLists
import dk.bjarkebjarke.tally.testing.FakeSessionState
import dk.bjarkebjarke.tally.testing.shown
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

// trace: M2-198.1 LIST-07.5
// trace: M2-180.5

/** M2-30.1 (LIST-02): the create-list dialog's state and what it creates, with a fake. */
@OptIn(ExperimentalCoroutinesApi::class)
class CreateListViewModelTest {
    private val lists = FakeLists("sam")
    private val session = FakeSessionState(signedIn = true)

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun model() = CreateListViewModel(lists, SavedStateHandle(), session)

    private suspend fun stored() = lists.shown()

    @Test
    fun theDialogIsClosedUntilOpened() {
        model().uiState.value shouldBe null
    }

    @Test
    fun opensWithAnEmptyNameAndThePlainTypeChosen() {
        val model = model()
        model.open()
        model.uiState.value shouldBe CreateListDraft("", ListKind.PLAIN, null)
    }

    @Test
    fun anEmptyNameShowsTheFieldErrorAndCreatesNothing() =
        runTest {
            val model = model().apply { open() }
            model.create()
            model.uiState.value shouldBe CreateListDraft("", ListKind.PLAIN, NameError.Empty)
            stored() shouldBe emptyList()
            model.created.value shouldBe null
        }

    @Test
    fun aBlankNameIsEmpty() =
        runTest {
            val model = model().apply { open() }
            model.nameChanged("    ")
            model.create()
            model.uiState.value?.error shouldBe NameError.Empty
            stored() shouldBe emptyList()
        }

    @Test
    fun aNameOver80CharactersIsTooLongAndCreatesNothing() =
        runTest {
            val model = model().apply { open() }
            model.nameChanged("x".repeat(81))
            model.create()
            model.uiState.value?.error shouldBe NameError.TooLong
            stored() shouldBe emptyList()
        }

    @Test
    fun typingClearsTheFieldError() =
        runTest {
            val model = model().apply { open() }
            model.create()
            model.nameChanged("M")
            model.uiState.value shouldBe CreateListDraft("M", ListKind.PLAIN, null)
        }

    // trace: M2-372 SYNC-01.5
    @Test
    fun aListThatCouldNotBeSavedClosesTheDialogSoTheMessageBehindItShows() =
        runTest {
            val refusing =
                object : Lists by lists {
                    override suspend fun create(
                        kind: ListKind,
                        name: String,
                    ) = ListCreation.NoRoom
                }
            val model = CreateListViewModel(refusing, SavedStateHandle(), session).apply { open() }
            model.nameChanged("Movies")
            model.create()
            model.uiState.value shouldBe null
            model.created.value shouldBe null
        }

    @Test
    fun createsAPrivatePlainListWithTheTrimmedNameClosesAndReportsTheId() =
        runTest {
            val model = model().apply { open() }
            model.nameChanged("  Movies \n")
            model.create()
            val list = stored().single()
            list.name shouldBe "Movies"
            list.kind shouldBe ListKind.PLAIN
            list.sharedWith shouldBe null
            model.created.value shouldBe CreatedList(list.id, ListKind.PLAIN)
            model.uiState.value shouldBe null
        }

    @Test
    fun theTypeChosenHereIsTheTypeCreated() =
        runTest {
            val model = model().apply { open() }
            model.nameChanged("Mobiles")
            model.kindChosen(ListKind.COLLECTION)
            model.create()
            stored().single().kind shouldBe ListKind.COLLECTION
            model.created.value shouldBe CreatedList(stored().single().id, ListKind.COLLECTION)
        }

    @Test
    fun cancelCreatesNothingAndTheNextOpeningStartsFresh() =
        runTest {
            val model = model().apply { open() }
            model.nameChanged("Movies")
            model.kindChosen(ListKind.COLLECTION)
            model.cancel()
            model.uiState.value shouldBe null
            stored() shouldBe emptyList()
            model.open()
            model.uiState.value shouldBe CreateListDraft("", ListKind.PLAIN, null)
        }

    @Test
    fun theScreenOpeningTheNewListClearsItsId() =
        runTest {
            val model = model().apply { open() }
            model.nameChanged("Movies")
            model.create()
            model.createdShown()
            model.created.value shouldBe null
        }

    @Test
    fun createWhileTheDialogIsClosedMakesNoList() =
        runTest {
            model().create()
            stored() shouldBe emptyList()
        }

    /** The saved values a new process starts from. */
    private fun SavedStateHandle.afterDeath() = SavedStateHandle(keys().associateWith { get<Any>(it) })

    @Test
    fun anOpenDraftComesBackAfterProcessDeathWithItsNameAndType() {
        val saved = SavedStateHandle()
        CreateListViewModel(lists, saved, session).apply {
            open()
            nameChanged("Films")
            kindChosen(ListKind.COLLECTION)
        }
        CreateListViewModel(lists, saved.afterDeath(), session).uiState.value shouldBe
            CreateListDraft("Films", ListKind.COLLECTION, null)
    }

    @Test
    fun aClosedDialogStaysClosedAfterProcessDeath() {
        val saved = SavedStateHandle()
        CreateListViewModel(lists, saved, session).apply {
            open()
            nameChanged("Films")
            cancel()
        }
        CreateListViewModel(lists, saved.afterDeath(), session).uiState.value shouldBe null
    }

    @Test
    fun aCreatedListLeavesNoDraftToComeBack() =
        runTest {
            val saved = SavedStateHandle()
            CreateListViewModel(lists, saved, session).apply {
                open()
                nameChanged("Films")
                create()
            }
            CreateListViewModel(lists, saved.afterDeath(), session).uiState.value shouldBe null
            stored().size shouldBe 1
        }

    @Test
    fun aSignOutDropsTheDraftAndItsSavedCopy() {
        val saved = SavedStateHandle()
        val model = CreateListViewModel(lists, saved, session)
        model.open()
        model.nameChanged("Surprise for Alex")
        session.signedIn = false
        model.uiState.value shouldBe null
        CreateListViewModel(lists, saved.afterDeath(), FakeSessionState()).uiState.value shouldBe null
    }

    @Test
    fun aDraftRestoredWhileNobodyIsSignedInIsDropped() {
        val saved = SavedStateHandle()
        CreateListViewModel(lists, saved, session).apply {
            open()
            nameChanged("Surprise for Alex")
        }
        session.signedIn = false
        CreateListViewModel(lists, saved.afterDeath(), session).uiState.value shouldBe null
    }

    @Test
    fun aSignOutForgetsTheListThatWasToBeOpened() {
        val model = model().apply { open() }
        model.nameChanged("Films")
        model.create()
        model.created.value shouldNotBe null
        session.signedIn = false
        model.created.value shouldBe null
    }

    @Test
    fun aCreateThatAnswersAfterASignOutIsNotOpened() {
        val gate = CompletableDeferred<Unit>()
        val slow =
            object : Lists by lists {
                override suspend fun create(
                    kind: ListKind,
                    name: String,
                ): ListCreation {
                    gate.await()
                    return lists.create(kind, name)
                }
            }
        val model = CreateListViewModel(slow, SavedStateHandle(), session)
        model.open()
        model.nameChanged("Films")
        model.create()
        session.signedIn = false
        session.signedIn = true
        model.open()
        gate.complete(Unit)
        model.created.value shouldBe null
        model.uiState.value shouldBe CreateListDraft("", ListKind.PLAIN, null)
    }
}
