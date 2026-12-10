package dk.bjarkebjarke.tally.home

import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.testing.FakeLists
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

/** M2-30.1 (LIST-02): the create-list dialog's state and what it creates, with a fake. */
@OptIn(ExperimentalCoroutinesApi::class)
class CreateListViewModelTest {
    private val lists = FakeLists("sam")
    private val created = mutableListOf<String>()

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun model() = CreateListViewModel(lists)

    private suspend fun stored() = lists.overview().first()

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
            model.create { created += it }
            model.uiState.value shouldBe CreateListDraft("", ListKind.PLAIN, NameError.Empty)
            stored() shouldBe emptyList()
            created shouldBe emptyList()
        }

    @Test
    fun aBlankNameIsEmpty() =
        runTest {
            val model = model().apply { open() }
            model.nameChanged("    ")
            model.create { created += it }
            model.uiState.value?.error shouldBe NameError.Empty
            stored() shouldBe emptyList()
        }

    @Test
    fun aNameOver80CharactersIsTooLongAndCreatesNothing() =
        runTest {
            val model = model().apply { open() }
            model.nameChanged("x".repeat(81))
            model.create { created += it }
            model.uiState.value?.error shouldBe NameError.TooLong
            stored() shouldBe emptyList()
        }

    @Test
    fun typingClearsTheFieldError() =
        runTest {
            val model = model().apply { open() }
            model.create { created += it }
            model.nameChanged("M")
            model.uiState.value shouldBe CreateListDraft("M", ListKind.PLAIN, null)
        }

    @Test
    fun createsAPrivatePlainListWithTheTrimmedNameClosesAndReportsTheId() =
        runTest {
            val model = model().apply { open() }
            model.nameChanged("  Movies \n")
            model.create { created += it }
            val list = stored().single()
            list.name shouldBe "Movies"
            list.kind shouldBe ListKind.PLAIN
            list.sharedWith shouldBe null
            created shouldBe listOf(list.id)
            model.uiState.value shouldBe null
        }

    @Test
    fun theTypeChosenHereIsTheTypeCreated() =
        runTest {
            val model = model().apply { open() }
            model.nameChanged("Mobiles")
            model.kindChosen(ListKind.COLLECTION)
            model.create { created += it }
            stored().single().kind shouldBe ListKind.COLLECTION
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
    fun aSecondCreateWhileOneIsDoneDoesNotMakeASecondList() =
        runTest {
            val model = model().apply { open() }
            model.nameChanged("Movies")
            model.create { created += it }
            model.create { created += it } // the dialog is closed: nothing to create
            stored().size shouldBe 1
            created.size shouldBe 1
        }
}
