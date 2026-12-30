package dk.bjarkebjarke.tally.account

import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.account.Renaming
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeProfileRepository
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

// trace: M1-39.4 AUTH-12.4

/** M1-39.4 (AUTH-12, wireframe 43): Account's "Your name" and its edit, with fakes. */
@OptIn(ExperimentalCoroutinesApi::class)
class YourNameViewModelTest {
    private val profiles = FakeProfileRepository().apply { name.value = "Sam Jensen" }
    private val connectivity = FakeConnectivity()

    private val dispatcher = UnconfinedTestDispatcher()
    private val screen = CoroutineScope(dispatcher)

    @Before
    fun mainDispatcher() = Dispatchers.setMain(dispatcher)

    @After
    fun resetDispatcher() {
        screen.cancel()
        Dispatchers.resetMain()
    }

    /** A view model whose state a screen shows, as the root does. */
    private fun viewModel() =
        YourNameViewModel(profiles, connectivity, SavedStateHandle())
            .also { screen.launch { it.uiState.collect {} } }

    private fun editing(name: String) =
        viewModel().apply {
            edit()
            nameChanged(name)
        }

    // trace: M2-343
    @Test
    fun theNameIsListenedToOnlyWhileAScreenShowsItAndForFiveSecondsAfter() {
        val viewModel = YourNameViewModel(profiles, connectivity, SavedStateHandle())
        profiles.name.subscriptionCount.value shouldBe 0
        val shown = screen.launch { viewModel.uiState.collect {} }
        profiles.name.subscriptionCount.value shouldBe 1
        shown.cancel()
        dispatcher.scheduler.advanceTimeBy(4_999)
        dispatcher.scheduler.runCurrent()
        profiles.name.subscriptionCount.value shouldBe 1
        dispatcher.scheduler.advanceTimeBy(2)
        dispatcher.scheduler.runCurrent()
        profiles.name.subscriptionCount.value shouldBe 0
    }

    // trace: M2-343
    @Test
    fun anOpenDialogStaysOverAStopAndASignOutMeanwhileClosesItWhenShownAgain() {
        val viewModel = YourNameViewModel(profiles, connectivity, SavedStateHandle())

        fun stop(shown: Job) {
            shown.cancel()
            dispatcher.scheduler.advanceTimeBy(5_001)
            dispatcher.scheduler.runCurrent()
        }
        var shown = screen.launch { viewModel.uiState.collect {} }
        viewModel.edit()
        viewModel.nameChanged("Sammy")
        stop(shown)
        shown = screen.launch { viewModel.uiState.collect {} }
        viewModel.uiState.value.editing shouldBe NameEdit("Sammy")
        stop(shown)
        profiles.name.value = null
        screen.launch { viewModel.uiState.collect {} }
        viewModel.uiState.value shouldBe YourNameUiState()
    }

    @Test
    fun theRowShowsTheSavedNameAndFollowsIt() {
        val viewModel = viewModel()
        viewModel.uiState.value shouldBe YourNameUiState(saved = "Sam Jensen")
        profiles.name.value = "Sam"
        viewModel.uiState.value.saved shouldBe "Sam"
    }

    @Test
    fun editOpensTheDialogWithTheSavedName() {
        val viewModel = viewModel()
        viewModel.edit()
        viewModel.uiState.value.editing shouldBe NameEdit("Sam Jensen")
    }

    @Test
    fun saveRenamesWithTheTrimmedNameClosesTheDialogAndTheRowShowsTheNewName() {
        profiles.renameSaves = true
        val viewModel = editing("  Sammy \t")
        viewModel.save()
        profiles.renamed shouldBe listOf("Sammy")
        viewModel.uiState.value shouldBe YourNameUiState(saved = "Sammy")
    }

    @Test
    fun anEmptyOrBlankNameIsAFieldErrorAndNothingIsRenamed() {
        for (blank in listOf("", "   ")) {
            val viewModel = editing(blank)
            viewModel.save()
            viewModel.uiState.value.editing shouldBe NameEdit(blank, error = NameError.Empty)
        }
        profiles.renamed shouldBe emptyList()
    }

    @Test
    fun aNameOf51CodePointsIsAFieldErrorAnd50AreRenamed() {
        val fifty = "😀".repeat(50) // 50 code points, 100 UTF-16 units (P4)
        val viewModel = editing(fifty + "a")
        viewModel.save()
        viewModel.uiState.value.editing shouldBe NameEdit(fifty + "a", error = NameError.TooLong)
        profiles.renamed shouldBe emptyList()
        viewModel.nameChanged(fifty)
        viewModel.save()
        profiles.renamed shouldBe listOf(fifty)
    }

    @Test
    fun typingClearsTheErrorAndTheMessage() {
        val viewModel = editing("")
        viewModel.save()
        viewModel.nameChanged("S")
        viewModel.uiState.value.editing shouldBe NameEdit("S")
        connectivity.online = false
        viewModel.save()
        viewModel.nameChanged("Sa")
        viewModel.uiState.value.editing shouldBe NameEdit("Sa")
    }

    @Test
    fun offlineSaysItNeedsAConnectionKeepsTheDialogAndRenamesNothing() {
        connectivity.online = false
        val viewModel = editing("Sammy")
        viewModel.save()
        viewModel.uiState.value.editing shouldBe NameEdit("Sammy", message = NameEditMessage.NeedsConnection)
        profiles.renamed shouldBe emptyList()
    }

    @Test
    fun aFailedRenameSaysSoAndKeepsTheDialogAndTheSavedName() {
        profiles.renaming = Renaming.Failed
        val viewModel = editing("Sammy")
        viewModel.save()
        viewModel.uiState.value shouldBe
            YourNameUiState("Sam Jensen", NameEdit("Sammy", message = NameEditMessage.Failed))
    }

    // trace: M2-372.1.2.1
    @Test
    fun aRenameOnAFullPhoneSaysSoAndKeepsWhatWasTypedForTheNextSave() {
        profiles.renaming = Renaming.NoRoom
        val viewModel = editing("Sammy")
        viewModel.save()
        viewModel.uiState.value shouldBe
            YourNameUiState("Sam Jensen", NameEdit("Sammy", message = NameEditMessage.OutOfStorage))
        profiles.renaming = Renaming.Renamed
        viewModel.save()
        viewModel.uiState.value.editing shouldBe null
        profiles.renamed shouldBe listOf("Sammy", "Sammy")
    }

    @Test
    fun saveIsBusyWhileTheRenameRunsAndASecondSaveDoesNothing() {
        val gate = CompletableDeferred<Unit>()
        profiles.renameGate = gate
        val viewModel = editing("Sammy")
        viewModel.save()
        viewModel.uiState.value.editing shouldBe NameEdit("Sammy", saving = true)
        viewModel.save()
        profiles.renamed shouldBe listOf("Sammy")
        gate.complete(Unit)
        viewModel.uiState.value.editing shouldBe null
    }

    @Test
    fun cancelClosesTheDialogWithoutRenaming() {
        val viewModel = editing("Sammy")
        viewModel.cancel()
        viewModel.uiState.value shouldBe YourNameUiState(saved = "Sam Jensen")
        profiles.renamed shouldBe emptyList()
    }

    @Test
    fun aRenameCancelledWhileItRunsDoesNotTouchTheNextDialog() {
        val gate = CompletableDeferred<Unit>()
        profiles.renameGate = gate
        profiles.renaming = Renaming.Failed
        val viewModel = editing("Sammy")
        viewModel.save()
        viewModel.cancel()
        viewModel.edit()
        gate.complete(Unit)
        viewModel.uiState.value.editing shouldBe NameEdit("Sam Jensen")
    }

    @Test
    fun beforeTheSavedNameIsReadTheRowOpensNothing() {
        profiles.name.value = null
        val viewModel = viewModel()
        viewModel.edit()
        viewModel.uiState.value.editing shouldBe null
        profiles.name.value = "Sam Jensen"
        viewModel.edit()
        viewModel.uiState.value.editing shouldBe NameEdit("Sam Jensen")
    }

    @Test
    fun anOpenDialogIsNotReplacedByASecondEdit() {
        val viewModel = editing("Sammy")
        viewModel.edit()
        viewModel.uiState.value.editing shouldBe NameEdit("Sammy")
    }

    @Test
    fun typingWhileTheRenameRunsIsIgnored() {
        profiles.renameGate = CompletableDeferred()
        val viewModel = editing("Sammy")
        viewModel.save()
        viewModel.nameChanged("Sammy J")
        viewModel.uiState.value.editing shouldBe NameEdit("Sammy", saving = true)
    }

    @Test
    fun aRenameRunningAtSignOutDoesNotReachADialogAfterTheNextSignIn() {
        val gate = CompletableDeferred<Unit>()
        profiles.renameGate = gate
        profiles.renaming = Renaming.Failed
        val viewModel = editing("Sammy")
        viewModel.save()
        profiles.name.value = null
        profiles.name.value = "Alex"
        viewModel.edit()
        gate.complete(Unit)
        viewModel.uiState.value.editing shouldBe NameEdit("Alex")
    }

    @Test
    fun signingOutClosesTheDialog() {
        val viewModel = editing("Sammy")
        profiles.name.value = null
        viewModel.uiState.value shouldBe YourNameUiState()
    }
}
