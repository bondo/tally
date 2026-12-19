package dk.bjarkebjarke.tally.account

import dk.bjarkebjarke.tally.domain.session.PasswordAccount
import dk.bjarkebjarke.tally.domain.session.PasswordAnswer
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakePasswordAuthentication
import dk.bjarkebjarke.tally.testing.NothingToClear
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

// trace: M1-22.2 AUTH-11.1 AUTH-11.2
// trace: M2-49.3.3 AUTH-04.4 AUTH-09.3
// trace: M2-49.3.4 AUTH-04.4 AUTH-09.3

/** M1-22.2 (AUTH-11, OQ-26, SYNC-03): what "Change password" leaves on wireframe 32, with a fake for each answer. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChangePasswordViewModelTest {
    private val connectivity = FakeConnectivity()
    private val authentication = FakePasswordAuthentication()

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun viewModel(
        current: String = CURRENT,
        new: String = NEW,
    ) = ChangePasswordViewModel(PasswordAccount(connectivity, authentication, NothingToClear) { 0L }).also {
        it.currentPasswordChanged(current)
        it.newPasswordChanged(new)
    }

    private fun ChangePasswordViewModel.state() = uiState.value

    @Test
    fun startsEmptyWithBothPasswordsHidden() {
        ChangePasswordViewModel(PasswordAccount(connectivity, authentication, NothingToClear) { 0L }).state() shouldBe
            ChangePasswordUiState(currentVisible = false, newVisible = false)
    }

    @Test
    fun aChangedPasswordEmptiesTheFormAndSaysSo() {
        val viewModel = viewModel()
        viewModel.changePassword()
        authentication.steps shouldBe listOf("reauthenticate", "updatePassword")
        authentication.passwords shouldBe listOf(CURRENT, NEW)
        viewModel.state() shouldBe ChangePasswordUiState(changed = true)
    }

    @Test
    fun theChangedFlagIsSpentOnceShown() {
        val viewModel = viewModel()
        viewModel.changePassword()
        viewModel.changedShown()
        viewModel.state() shouldBe ChangePasswordUiState()
    }

    @Test
    fun aRefusedCurrentPasswordMarksThatFieldAndChangesNothing() {
        authentication.reauthenticateAnswer = PasswordAnswer.Refused
        val viewModel = viewModel()
        viewModel.changePassword()
        authentication.steps shouldBe listOf("reauthenticate")
        with(viewModel.state()) {
            currentWrong shouldBe true
            newTooShort shouldBe false
            error shouldBe null
            changed shouldBe false
            busy shouldBe false
            currentPassword shouldBe CURRENT
            newPassword shouldBe NEW
        }
    }

    @Test
    fun aCurrentPasswordThatNeedsACodeKeepsTheFormAndChangesNothingYet() {
        authentication.reauthenticateAnswer = PasswordAnswer.SecondFactorRequired
        val viewModel = viewModel()
        viewModel.changePassword()
        authentication.steps shouldBe listOf("reauthenticate")
        viewModel.state() shouldBe ChangePasswordUiState(CURRENT, NEW, secondFactorNeeded = true)
        viewModel.secondFactorShown()
        viewModel.state() shouldBe ChangePasswordUiState(CURRENT, NEW)
    }

    @Test
    fun theCodeAcceptedSetsTheNewPasswordWithoutAskingForTheCurrentOneAgain() {
        authentication.reauthenticateAnswer = PasswordAnswer.SecondFactorRequired
        val viewModel = viewModel()
        viewModel.changePassword()
        viewModel.secondFactorShown()
        authentication.steps.clear()
        authentication.passwords.clear()
        viewModel.secondFactorDone()
        authentication.steps shouldBe listOf("updatePassword")
        authentication.passwords shouldBe listOf(NEW)
        viewModel.state() shouldBe ChangePasswordUiState(changed = true)
    }

    @Test
    fun afterTheCodeAFailedUpdateKeepsTheFormWithItsError() {
        authentication.reauthenticateAnswer = PasswordAnswer.SecondFactorRequired
        authentication.updatePasswordAnswer = PasswordAnswer.NoConnection
        val viewModel = viewModel()
        viewModel.changePassword()
        viewModel.secondFactorShown()
        viewModel.secondFactorDone()
        viewModel.state() shouldBe ChangePasswordUiState(CURRENT, NEW, error = ChangePasswordError.NeedsConnection)
        authentication.updatePasswordAnswer = PasswordAnswer.WeakPassword
        viewModel.changePassword()
        viewModel.secondFactorShown()
        viewModel.secondFactorDone()
        viewModel.state() shouldBe ChangePasswordUiState(CURRENT, NEW, newTooShort = true)
    }

    @Test
    fun anExpiredCodeEndsTheChangeWithItsOwnMessageAndSetsNothing() {
        authentication.reauthenticateAnswer = PasswordAnswer.SecondFactorRequired
        val viewModel = viewModel()
        viewModel.changePassword()
        viewModel.secondFactorShown()
        viewModel.secondFactorExpired()
        authentication.steps shouldBe listOf("reauthenticate")
        viewModel.state() shouldBe
            ChangePasswordUiState(CURRENT, NEW, error = ChangePasswordError.SecondFactorExpired)
        viewModel.newPasswordChanged("$NEW!")
        viewModel.state().error shouldBe null
    }

    @Test
    fun withNoCodeStepAcceptedChangesNothingAndAnExpiryOnlyShowsItsMessage() {
        val viewModel = viewModel()
        viewModel.secondFactorDone()
        viewModel.state() shouldBe ChangePasswordUiState(CURRENT, NEW)
        viewModel.secondFactorExpired()
        viewModel.state() shouldBe ChangePasswordUiState(CURRENT, NEW, error = ChangePasswordError.SecondFactorExpired)
        authentication.steps shouldBe emptyList()
    }

    @Test
    fun theCodeIsAcceptedOnce() {
        authentication.reauthenticateAnswer = PasswordAnswer.SecondFactorRequired
        authentication.updatePasswordAnswer = PasswordAnswer.NoConnection
        val viewModel = viewModel()
        viewModel.changePassword()
        viewModel.secondFactorShown()
        viewModel.secondFactorDone()
        viewModel.secondFactorDone()
        authentication.steps shouldBe listOf("reauthenticate", "updatePassword")
    }

    @Test
    fun anEmptyCurrentPasswordIsWrongAndAsksNothing() {
        val viewModel = viewModel(current = "")
        viewModel.changePassword()
        authentication.steps shouldBe emptyList()
        viewModel.state().currentWrong shouldBe true
    }

    @Test
    fun aNewPasswordUnder12CharactersMarksThatFieldAndAsksNothing() {
        for (new in listOf("", "a".repeat(11), "😀".repeat(11))) {
            val viewModel = viewModel(new = new)
            viewModel.changePassword()
            viewModel.state().newTooShort shouldBe true
            viewModel.state().currentWrong shouldBe false
            viewModel.state().error shouldBe null
        }
        authentication.steps shouldBe emptyList()
    }

    @Test
    fun thePasswordPolicyRefusingTheNewOneMarksTheNewField() {
        authentication.updatePasswordAnswer = PasswordAnswer.WeakPassword
        val viewModel = viewModel()
        viewModel.changePassword()
        viewModel.state().newTooShort shouldBe true
        viewModel.state().changed shouldBe false
    }

    @Test
    fun offlineNeedsAConnectionAndAsksNothing() {
        connectivity.online = false
        val viewModel = viewModel()
        viewModel.changePassword()
        authentication.steps shouldBe emptyList()
        viewModel.state().error shouldBe ChangePasswordError.NeedsConnection
        viewModel.state().changed shouldBe false
    }

    @Test
    fun eachOtherAnswerShowsItsErrorUnderTheForm() {
        val cases =
            listOf(
                PasswordAnswer.TooManyAttempts to ChangePasswordError.TooManyAttempts,
                PasswordAnswer.NoConnection to ChangePasswordError.NeedsConnection,
                PasswordAnswer.Failed to ChangePasswordError.Failed,
            )
        for ((answer, error) in cases) {
            authentication.reauthenticateAnswer = answer
            val viewModel = viewModel()
            viewModel.changePassword()
            viewModel.state().error shouldBe error
            viewModel.state().currentWrong shouldBe false
            viewModel.state().newTooShort shouldBe false
            viewModel.state().busy shouldBe false
        }
    }

    @Test
    fun editingAFieldClearsItsOwnErrorAndTheErrorUnderTheForm() {
        authentication.reauthenticateAnswer = PasswordAnswer.Refused
        val viewModel = viewModel(new = "short")
        viewModel.changePassword()
        viewModel.state().newTooShort shouldBe true
        viewModel.newPasswordChanged(NEW)
        viewModel.state().newTooShort shouldBe false
        viewModel.changePassword()
        viewModel.state().currentWrong shouldBe true
        viewModel.currentPasswordChanged("other current")
        viewModel.state().currentWrong shouldBe false
        connectivity.online = false
        viewModel.changePassword()
        viewModel.state().error shouldBe ChangePasswordError.NeedsConnection
        viewModel.newPasswordChanged("$NEW!")
        viewModel.state().error shouldBe null
        viewModel.changePassword()
        viewModel.state().error shouldBe ChangePasswordError.NeedsConnection
        viewModel.currentPasswordChanged(CURRENT)
        viewModel.state().error shouldBe null
    }

    @Test
    fun editingOneFieldLeavesTheOtherFieldsError() {
        authentication.reauthenticateAnswer = PasswordAnswer.Refused
        val viewModel = viewModel()
        viewModel.changePassword()
        viewModel.newPasswordChanged("$NEW!")
        viewModel.state().currentWrong shouldBe true
    }

    @Test
    fun eachShowButtonTogglesOnlyItsOwnField() {
        val viewModel = viewModel()
        viewModel.toggleCurrentVisible()
        viewModel.state().currentVisible shouldBe true
        viewModel.state().newVisible shouldBe false
        viewModel.toggleNewVisible()
        viewModel.state().newVisible shouldBe true
        viewModel.toggleCurrentVisible()
        viewModel.state().currentVisible shouldBe false
        viewModel.state().newVisible shouldBe true
    }

    @Test
    fun aSecondTapWhileBusyChangesNothingMore() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        val viewModel = viewModel()
        viewModel.changePassword()
        viewModel.state().busy shouldBe true
        viewModel.changePassword()
        dispatcher.scheduler.advanceUntilIdle()
        authentication.steps shouldBe listOf("reauthenticate", "updatePassword")
        viewModel.state().busy shouldBe false
    }

    @Test
    fun anExpiryWhileTheRunAfterTheCodeGoesOnChangesNothing() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        authentication.reauthenticateAnswer = PasswordAnswer.SecondFactorRequired
        val viewModel = viewModel()
        viewModel.changePassword()
        dispatcher.scheduler.advanceUntilIdle()
        viewModel.secondFactorShown()
        viewModel.secondFactorDone()
        viewModel.secondFactorExpired()
        viewModel.state().error shouldBe null
        viewModel.state().busy shouldBe true
        dispatcher.scheduler.advanceUntilIdle()
        viewModel.state() shouldBe ChangePasswordUiState(changed = true)
    }

    /** Runs "Change password", edits a field while Firebase answers [answer], and gives back the state after. */
    private fun answerAfterEditing(
        answer: PasswordAnswer,
        edit: ChangePasswordViewModel.() -> Unit,
    ): ChangePasswordUiState {
        authentication.reauthenticateAnswer = answer
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        val viewModel = viewModel()
        viewModel.changePassword()
        viewModel.edit()
        dispatcher.scheduler.advanceUntilIdle()
        return viewModel.state()
    }

    /** The state while a second tap's call runs, after the first one's answer left its errors (#612). */
    private fun busyAfterSecondTap(
        reauthenticate: PasswordAnswer = PasswordAnswer.Done,
        update: PasswordAnswer = PasswordAnswer.Done,
        online: Boolean = true,
    ): Pair<ChangePasswordUiState, ChangePasswordUiState> {
        authentication.reauthenticateAnswer = reauthenticate
        authentication.updatePasswordAnswer = update
        connectivity.online = online
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        val viewModel = viewModel()
        viewModel.changePassword()
        dispatcher.scheduler.advanceUntilIdle()
        val before = viewModel.state()
        viewModel.changePassword()
        return before to viewModel.state()
    }

    @Test
    fun tappingAgainClearsTheCurrentPasswordErrorWhileItRuns() {
        val (before, running) = busyAfterSecondTap(reauthenticate = PasswordAnswer.Refused)
        before.currentWrong shouldBe true
        running.busy shouldBe true
        running.currentWrong shouldBe false
    }

    @Test
    fun tappingAgainClearsTheNewPasswordErrorWhileItRuns() {
        val (before, running) = busyAfterSecondTap(update = PasswordAnswer.WeakPassword)
        before.newTooShort shouldBe true
        running.busy shouldBe true
        running.newTooShort shouldBe false
    }

    @Test
    fun tappingAgainClearsTheErrorUnderTheFormWhileItRuns() {
        val (before, running) = busyAfterSecondTap(online = false)
        before.error shouldBe ChangePasswordError.NeedsConnection
        running.busy shouldBe true
        running.error shouldBe null
    }

    @Test
    fun aFieldErrorIsNotShownForAPasswordEditedWhileChanging() {
        with(answerAfterEditing(PasswordAnswer.Refused) { currentPasswordChanged("fixed typo") }) {
            currentWrong shouldBe false
            busy shouldBe false
            currentPassword shouldBe "fixed typo"
        }
    }

    @Test
    fun aPolicyRefusalIsNotShownForANewPasswordEditedWhileChanging() {
        authentication.updatePasswordAnswer = PasswordAnswer.WeakPassword
        answerAfterEditing(PasswordAnswer.Done) { newPasswordChanged("$NEW!") }.newTooShort shouldBe false
    }

    @Test
    fun aPolicyRefusalStaysForTheCurrentPasswordEditedWhileChanging() {
        authentication.updatePasswordAnswer = PasswordAnswer.WeakPassword
        answerAfterEditing(PasswordAnswer.Done) { currentPasswordChanged("other") }.newTooShort shouldBe true
    }

    @Test
    fun editingTheOtherFieldWhileChangingKeepsTheFieldError() {
        with(answerAfterEditing(PasswordAnswer.Refused) { newPasswordChanged("$NEW!") }) {
            currentWrong shouldBe true
            newPassword shouldBe "$NEW!"
            busy shouldBe false
        }
    }

    @Test
    fun theErrorUnderTheFormIsShownThoughAFieldWasEditedWhileChanging() {
        answerAfterEditing(PasswordAnswer.NoConnection) { newPasswordChanged("$NEW!") }.error shouldBe
            ChangePasswordError.NeedsConnection
    }

    @Test
    fun aChangeThatWentThroughEmptiesTheFormEvenIfEditedMeanwhile() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        val viewModel = viewModel()
        viewModel.changePassword()
        viewModel.newPasswordChanged("$NEW!")
        dispatcher.scheduler.advanceUntilIdle()
        viewModel.state() shouldBe ChangePasswordUiState(changed = true)
    }

    /** M1-22.3: leaving empties the form (the passwords leave memory); a running change keeps it until answered. */
    @Test
    fun closingEmptiesTheFormUnlessAChangeRuns() {
        authentication.reauthenticateAnswer = PasswordAnswer.Refused
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        val viewModel = viewModel()
        viewModel.toggleNewVisible()
        viewModel.changePassword()
        viewModel.closed()
        viewModel.state() shouldBe ChangePasswordUiState(CURRENT, NEW, newVisible = true, busy = true)
        dispatcher.scheduler.advanceUntilIdle()
        viewModel.state().currentWrong shouldBe true
        viewModel.closed()
        viewModel.state() shouldBe ChangePasswordUiState()
    }

    private companion object {
        const val CURRENT = "old password 1"
        const val NEW = "a new password 2"
    }
}
