package dk.bjarkebjarke.tally.account

import dk.bjarkebjarke.tally.domain.session.PasswordAccount
import dk.bjarkebjarke.tally.domain.session.PasswordAnswer
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakePasswordAuthentication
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
    ) = ChangePasswordViewModel(PasswordAccount(connectivity, authentication) { 0L }).also {
        it.currentPasswordChanged(current)
        it.newPasswordChanged(new)
    }

    private fun ChangePasswordViewModel.state() = uiState.value

    @Test
    fun startsEmptyWithBothPasswordsHidden() {
        ChangePasswordViewModel(PasswordAccount(connectivity, authentication) { 0L }).state() shouldBe
            ChangePasswordUiState()
        ChangePasswordUiState().currentVisible shouldBe false
        ChangePasswordUiState().newVisible shouldBe false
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
        connectivity.online = false
        viewModel.changePassword()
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
    fun anErrorIsNotShownForAPasswordEditedWhileChanging() {
        authentication.reauthenticateAnswer = PasswordAnswer.Refused
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        val viewModel = viewModel()
        viewModel.changePassword()
        viewModel.currentPasswordChanged("fixed typo")
        dispatcher.scheduler.advanceUntilIdle()
        with(viewModel.state()) {
            currentWrong shouldBe false
            error shouldBe null
            busy shouldBe false
            currentPassword shouldBe "fixed typo"
        }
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

    private companion object {
        const val CURRENT = "old password 1"
        const val NEW = "a new password 2"
    }
}
