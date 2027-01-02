package dk.bjarkebjarke.tally.start

import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.account.NameSaving
import dk.bjarkebjarke.tally.testing.FakeAccountProfiles
import dk.bjarkebjarke.tally.testing.FakeProfileRepository
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

// trace: M1-39.2 AUTH-01.5 AUTH-12.2
// trace: M2-372.1.1 SYNC-01.7

/** M1-39.2 (AUTH-12, wireframe 42): the name step's state, prefilled from the Auth profile, saved by Continue. */
@OptIn(ExperimentalCoroutinesApi::class)
class NameStepViewModelTest {
    private val accounts = FakeAccountProfiles(AccountProfile(name = "Sam Jensen", email = "sam@example.com"))
    private val names = FakeProfileRepository()

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun step(savedState: SavedStateHandle = SavedStateHandle()) = NameStepViewModel(accounts, names, savedState)

    @Test
    fun aGoogleAccountStartsWithItsGoogleName() {
        step().uiState.value shouldBe NameStepUiState(name = "Sam Jensen", fromGoogle = true)
    }

    @Test
    fun anAccountWithoutAProfileNameStartsEmptyAndNotFromGoogle() {
        accounts.profile = AccountProfile(name = null, email = "kim@example.com")
        step().uiState.value shouldBe NameStepUiState(name = "", fromGoogle = false)
    }

    @Test
    fun continueSavesTheTrimmedNameOnce() {
        val viewModel = step()
        viewModel.nameChanged("  Sam J ")
        viewModel.save()
        names.saved shouldBe listOf("Sam J")
        viewModel.uiState.value.busy shouldBe false
        viewModel.uiState.value.nameError shouldBe null
    }

    @Test
    fun theGoogleNameIsSavedAsItIsWhenLeftUnchanged() {
        step().save()
        names.saved shouldBe listOf("Sam Jensen")
    }

    @Test
    fun anEmptyOrBlankNameShowsEnterYourNameAndSavesNothing() {
        val viewModel = step()
        for (blank in listOf("", "   ")) {
            viewModel.nameChanged(blank)
            viewModel.save()
            viewModel.uiState.value.nameError shouldBe NameError.Empty
        }
        names.saved shouldBe emptyList()
    }

    @Test
    fun aNameOf51CodePointsIsRefusedAnd50AreSaved() {
        val viewModel = step()
        viewModel.nameChanged("😀".repeat(51))
        viewModel.save()
        viewModel.uiState.value.nameError shouldBe NameError.TooLong
        names.saved shouldBe emptyList()
        viewModel.nameChanged("😀".repeat(50))
        viewModel.save()
        names.saved shouldBe listOf("😀".repeat(50))
    }

    @Test
    fun editingTheNameClearsItsError() {
        val viewModel = step()
        viewModel.nameChanged("")
        viewModel.save()
        viewModel.nameChanged("S")
        viewModel.uiState.value shouldBe NameStepUiState(name = "S", fromGoogle = true)
    }

    @Test
    fun aSecondTapWhileBusySavesNothingMore() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        val viewModel = step()
        viewModel.save()
        viewModel.uiState.value.busy shouldBe true
        viewModel.save()
        dispatcher.scheduler.advanceUntilIdle()
        names.saved shouldBe listOf("Sam Jensen")
        viewModel.uiState.value.busy shouldBe false
    }

    @Test
    fun theTypedNameSurvivesANewViewModelOnTheSameSavedState() {
        val savedState = SavedStateHandle()
        step(savedState).nameChanged("Sammy")
        step(savedState).uiState.value shouldBe NameStepUiState(name = "Sammy", fromGoogle = true)
    }

    @Test
    fun aFullPhoneSavesNothingSaysSoOnceAndKeepsTheTypedName() {
        val viewModel = step()
        viewModel.nameChanged("Sammy")
        names.saving = NameSaving.NoRoom
        viewModel.save()
        val typed = NameStepUiState(name = "Sammy", fromGoogle = true)
        viewModel.uiState.value shouldBe typed.copy(outOfStorage = true, refusals = 1)
        viewModel.messageShown()
        viewModel.uiState.value shouldBe typed.copy(refusals = 1)
        names.saved shouldBe emptyList()
        viewModel.save() // still full: told of again
        viewModel.uiState.value shouldBe typed.copy(outOfStorage = true, refusals = 2)
        names.saving = NameSaving.Queued
        viewModel.save() // room again, before the message was over
        viewModel.uiState.value shouldBe typed.copy(refusals = 2)
        names.saved shouldBe listOf("Sammy")
    }

    @Test
    fun aSaveThatFailsForAnotherReasonSaysNothingOfTheStorage() {
        names.saving = NameSaving.Failed
        val viewModel = step().apply { save() }
        viewModel.uiState.value shouldBe NameStepUiState(name = "Sam Jensen", fromGoogle = true)
    }

    /** PR 613 R1-02: a refused save brings the step back; after process death it still shows what was confirmed. */
    @Test
    fun theConfirmedNameSurvivesANewViewModelAfterContinue() {
        val savedState = SavedStateHandle()
        step(savedState).apply { nameChanged("Sammy") }.save()
        step(savedState).uiState.value shouldBe NameStepUiState(name = "Sammy", fromGoogle = true)
    }

    /**
     * PR 613 R1-01: the process died after another account signed in, before the step opened for it: the restored view
     * model starts from the new account's profile, never from the name the last account typed.
     */
    @Test
    fun aRestoredViewModelForAnotherAccountStartsFromItsOwnProfile() {
        val savedState = SavedStateHandle()
        step(savedState).nameChanged("Sammy")
        accounts.profile = AccountProfile(name = "Kim Larsen", email = "kim@example.com")
        step(savedState).uiState.value shouldBe NameStepUiState(name = "Kim Larsen", fromGoogle = true)
        accounts.profile = AccountProfile(name = null, email = "alex@example.com")
        step(savedState).uiState.value shouldBe NameStepUiState(name = "", fromGoogle = false)
    }

    /** A view model outlives a sign-out in its activity: another account never sees what the last one typed. */
    @Test
    fun anotherAccountStartsFromItsOwnProfileName() {
        val savedState = SavedStateHandle()
        val viewModel = step(savedState)
        viewModel.nameChanged("Sammy")
        accounts.profile = AccountProfile(name = "Kim Larsen", email = "kim@example.com")
        viewModel.opened()
        viewModel.uiState.value shouldBe NameStepUiState(name = "Kim Larsen", fromGoogle = true)
        step(savedState).uiState.value shouldBe NameStepUiState(name = "Kim Larsen", fromGoogle = true)
    }

    @Test
    fun anotherAccountWithoutAProfileNameStartsEmpty() {
        val viewModel = step()
        viewModel.nameChanged("Sammy")
        accounts.profile = AccountProfile(name = null, email = "kim@example.com")
        viewModel.opened()
        viewModel.uiState.value shouldBe NameStepUiState(name = "", fromGoogle = false)
    }

    /** Opened again for the same account (the screen recreated, as on rotation): the typed name and error stay. */
    @Test
    fun openingAgainForTheSameAccountKeepsWhatWasTyped() {
        val viewModel = step()
        viewModel.nameChanged("")
        viewModel.save()
        viewModel.opened()
        viewModel.uiState.value shouldBe NameStepUiState(name = "", fromGoogle = true, nameError = NameError.Empty)
    }
}
