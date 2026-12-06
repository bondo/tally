package dk.bjarkebjarke.tally.account

import dk.bjarkebjarke.tally.domain.account.AccountDeletion
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.account.DeleteAccount
import dk.bjarkebjarke.tally.domain.account.DeletionAnswer
import dk.bjarkebjarke.tally.domain.account.Reauthentication
import dk.bjarkebjarke.tally.domain.household.HouseholdDoc
import dk.bjarkebjarke.tally.domain.household.HouseholdFacts
import dk.bjarkebjarke.tally.domain.household.HouseholdStart
import dk.bjarkebjarke.tally.domain.session.GoogleIdToken
import dk.bjarkebjarke.tally.domain.session.PasswordAnswer
import dk.bjarkebjarke.tally.domain.session.SignOut
import dk.bjarkebjarke.tally.testing.FakeAccountProfiles
import dk.bjarkebjarke.tally.testing.FakeAuthentication
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import dk.bjarkebjarke.tally.testing.FakeHouseholds
import dk.bjarkebjarke.tally.testing.FakeLocalUserData
import dk.bjarkebjarke.tally.testing.FakePasswordAuthentication
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

private const val ME = "me"
private const val HOME = "home"
private const val PASSWORD = "correct horse battery"
private val PASSWORD_ACCOUNT = AccountProfile("Sam", "sam@example.com", hasPassword = true)
private val GOOGLE_ACCOUNT = AccountProfile("Sam", "sam@example.com", hasPassword = false)

/** The server for [ME]: what the household reads and the Firebase calls of Delete account answer. */
private class Server :
    HouseholdStart,
    AccountDeletion {
    val steps = mutableListOf<String>()
    var facts: HouseholdFacts? = HouseholdFacts.NoHousehold
    var othersStay: Boolean? = false
    var userDocDeleted = true
    var authAnswer = DeletionAnswer.Done
    var googleAnswer = DeletionAnswer.Done

    /** While set, deleting the user doc waits for it (a run in flight). */
    var gate: CompletableDeferred<Unit>? = null

    override fun signedInUid() = ME

    override suspend fun read(uid: String) = facts

    override suspend fun clear(uid: String) = true

    override suspend fun deleteOwnMember(
        uid: String,
        householdId: String,
    ) = true

    override suspend fun deleteRemovedMarkers(
        uid: String,
        householdId: String,
    ) = true

    override suspend fun cleanUpDeleted(
        uid: String,
        householdId: String,
    ) = true

    override suspend fun reauthenticateWithGoogle(idToken: String): DeletionAnswer {
        steps += "reauthenticateWithGoogle"
        return googleAnswer
    }

    override suspend fun hasOtherMembers(
        uid: String,
        householdId: String,
    ) = othersStay

    override suspend fun deleteUserDoc(uid: String): Boolean {
        steps += "deleteUserDoc"
        gate?.await()
        return userDocDeleted
    }

    override suspend fun deleteAuthUser(): DeletionAnswer {
        steps += "deleteAuthUser"
        return authAnswer
    }
}

/** M1-32.5 (AUTH-04, SYNC-03): what the Delete account dialogs show and what each button runs, over fakes. */
@OptIn(ExperimentalCoroutinesApi::class)
class DeleteAccountViewModelTest {
    private val connectivity = FakeConnectivity()
    private val server = Server()
    private val passwords = FakePasswordAuthentication()
    private val credentials = FakeGoogleCredentials()
    private val profiles = FakeAccountProfiles(PASSWORD_ACCOUNT)

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun viewModel() =
        DeleteAccountViewModel(
            DeleteAccount(
                connectivity,
                server,
                FakeHouseholds(),
                server,
                Reauthentication(passwords, credentials, server),
                SignOut(
                    connectivity,
                    FakeLocalUserData(),
                    FakeAuthentication(),
                    credentials,
                    CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher()),
                ),
            ),
            profiles,
        )

    private fun DeleteAccountViewModel.state() = uiState.value

    private fun DeleteAccountViewModel.atPasswordPrompt() =
        also {
            it.start()
            it.confirm()
        }

    private val ownerWithMembers = HouseholdFacts.InHousehold(HOME, true, HouseholdDoc.Live(ME))

    @Test
    fun startsWithNoDialog() {
        viewModel().state() shouldBe DeleteAccountUiState()
    }

    @Test
    fun startShowsTheConfirmAndWritesNothing() {
        val viewModel = viewModel()
        viewModel.start()
        viewModel.state() shouldBe DeleteAccountUiState(step = DeleteAccountStep.Confirm)
        server.steps shouldBe emptyList()
    }

    @Test
    fun anOwnerWithOtherMembersSeesTransferFirstAndNothingIsAsked() {
        server.facts = ownerWithMembers
        server.othersStay = true
        val viewModel = viewModel()
        viewModel.start()
        viewModel.state() shouldBe DeleteAccountUiState(step = DeleteAccountStep.TransferFirst)
        server.steps shouldBe emptyList()
        passwords.steps shouldBe emptyList()
    }

    @Test
    fun theLastMemberAndAPlainMemberSeeTheConfirm() {
        server.facts = ownerWithMembers
        server.othersStay = false
        val viewModel = viewModel()
        viewModel.start()
        viewModel.state().step shouldBe DeleteAccountStep.Confirm
    }

    @Test
    fun offlineStartShowsNeedsConnectionWithNoDialog() {
        connectivity.online = false
        val viewModel = viewModel()
        viewModel.start()
        viewModel.state() shouldBe DeleteAccountUiState(error = DeleteAccountError.NeedsConnection)
    }

    @Test
    fun aFailedReadAtStartShowsFailedWithNoDialog() {
        server.facts = null
        val viewModel = viewModel()
        viewModel.start()
        viewModel.state() shouldBe DeleteAccountUiState(error = DeleteAccountError.Failed)
    }

    @Test
    fun cancelClosesEveryDialogAndWritesNothing() {
        for (facts in listOf(HouseholdFacts.NoHousehold, ownerWithMembers)) {
            server.facts = facts
            server.othersStay = facts != HouseholdFacts.NoHousehold
            val viewModel = viewModel()
            viewModel.start()
            viewModel.cancel()
            viewModel.state() shouldBe DeleteAccountUiState()
        }
        server.steps shouldBe emptyList()
    }

    @Test
    fun confirmingAPasswordAccountAsksForTheirPasswordAndRunsNothing() {
        val viewModel = viewModel().atPasswordPrompt()
        viewModel.state() shouldBe DeleteAccountUiState(step = DeleteAccountStep.Password)
        server.steps shouldBe emptyList()
        passwords.steps shouldBe emptyList()
    }

    @Test
    fun cancelAtThePasswordPromptEmptiesThePassword() {
        val viewModel = viewModel().atPasswordPrompt()
        viewModel.passwordChanged(PASSWORD)
        viewModel.togglePasswordVisible()
        viewModel.cancel()
        viewModel.state() shouldBe DeleteAccountUiState()
    }

    @Test
    fun aCorrectPasswordDeletesTheAccountAndEmptiesTheForm() {
        val viewModel = viewModel().atPasswordPrompt()
        viewModel.passwordChanged(PASSWORD)
        viewModel.submitPassword()
        passwords.steps shouldBe listOf("reauthenticate")
        passwords.passwords shouldBe listOf(PASSWORD)
        server.steps shouldBe listOf("deleteUserDoc", "deleteAuthUser")
        viewModel.state() shouldBe DeleteAccountUiState()
    }

    @Test
    fun aWrongPasswordMarksTheFieldAndWritesNothing() {
        passwords.reauthenticateAnswer = PasswordAnswer.Refused
        val viewModel = viewModel().atPasswordPrompt()
        viewModel.passwordChanged(PASSWORD)
        viewModel.submitPassword()
        server.steps shouldBe emptyList()
        viewModel.state() shouldBe
            DeleteAccountUiState(step = DeleteAccountStep.Password, password = PASSWORD, passwordWrong = true)
    }

    @Test
    fun editingThePasswordClearsItsError() {
        passwords.reauthenticateAnswer = PasswordAnswer.Refused
        val viewModel = viewModel().atPasswordPrompt()
        viewModel.passwordChanged(PASSWORD)
        viewModel.submitPassword()
        viewModel.passwordChanged("$PASSWORD!")
        viewModel.state().passwordWrong shouldBe false
        viewModel.state().error shouldBe null
    }

    @Test
    fun anEmptyPasswordIsWrongAndAsksNothing() {
        val viewModel = viewModel().atPasswordPrompt()
        viewModel.submitPassword()
        passwords.steps shouldBe emptyList()
        viewModel.state().passwordWrong shouldBe true
        viewModel.state().step shouldBe DeleteAccountStep.Password
    }

    @Test
    fun theShowHideToggleFlipsAndHidesAgain() {
        val viewModel = viewModel().atPasswordPrompt()
        viewModel.state().passwordVisible shouldBe false
        viewModel.togglePasswordVisible()
        viewModel.state().passwordVisible shouldBe true
        viewModel.togglePasswordVisible()
        viewModel.state().passwordVisible shouldBe false
    }

    @Test
    fun aGoogleAccountConfirmsStraightToThePickerAndIsDeleted() {
        profiles.profile = GOOGLE_ACCOUNT
        val viewModel = viewModel()
        viewModel.start()
        viewModel.confirm()
        passwords.steps shouldBe emptyList()
        server.steps shouldBe listOf("reauthenticateWithGoogle", "deleteUserDoc", "deleteAuthUser")
        viewModel.state() shouldBe DeleteAccountUiState()
    }

    @Test
    fun aClosedPickerReturnsToTheConfirmWithoutAMessage() {
        profiles.profile = GOOGLE_ACCOUNT
        credentials.answer = GoogleIdToken.Cancelled
        val viewModel = viewModel()
        viewModel.start()
        viewModel.confirm()
        server.steps shouldBe emptyList()
        viewModel.state() shouldBe DeleteAccountUiState(step = DeleteAccountStep.Confirm)
    }

    @Test
    fun anotherGoogleAccountShowsWrongAccountOnTheConfirm() {
        profiles.profile = GOOGLE_ACCOUNT
        server.googleAnswer = DeletionAnswer.Refused
        val viewModel = viewModel()
        viewModel.start()
        viewModel.confirm()
        viewModel.state() shouldBe
            DeleteAccountUiState(step = DeleteAccountStep.Confirm, error = DeleteAccountError.WrongAccount)
        server.steps shouldBe listOf("reauthenticateWithGoogle")
    }

    @Test
    fun aPhoneWithNoGoogleAccountIsAFailureWithNoMessageOfItsOwn() {
        profiles.profile = GOOGLE_ACCOUNT
        credentials.answer = GoogleIdToken.NoAccount
        val viewModel = viewModel()
        viewModel.start()
        viewModel.confirm()
        viewModel.state() shouldBe
            DeleteAccountUiState(step = DeleteAccountStep.Confirm, error = DeleteAccountError.Failed)
    }

    @Test
    fun aGoogleRetryAfterAnErrorGoesOnAndDeletes() {
        profiles.profile = GOOGLE_ACCOUNT
        server.userDocDeleted = false
        val viewModel = viewModel()
        viewModel.start()
        viewModel.confirm()
        viewModel.state().error shouldBe DeleteAccountError.Failed
        server.userDocDeleted = true
        viewModel.confirm()
        viewModel.state() shouldBe DeleteAccountUiState()
    }

    @Test
    fun eachDomainErrorShowsOnTheStepItHappenedOn() {
        val cases =
            listOf(
                PasswordAnswer.TooManyAttempts to DeleteAccountError.TooManyAttempts,
                PasswordAnswer.NoConnection to DeleteAccountError.NeedsConnection,
                PasswordAnswer.Failed to DeleteAccountError.Failed,
            )
        for ((answer, error) in cases) {
            passwords.reauthenticateAnswer = answer
            val viewModel = viewModel().atPasswordPrompt()
            viewModel.passwordChanged(PASSWORD)
            viewModel.submitPassword()
            viewModel.state() shouldBe
                DeleteAccountUiState(step = DeleteAccountStep.Password, password = PASSWORD, error = error)
        }
    }

    @Test
    fun goingOfflineAfterTheConfirmShowsNeedsConnectionAndAsksNothing() {
        val viewModel = viewModel().atPasswordPrompt()
        viewModel.passwordChanged(PASSWORD)
        connectivity.online = false
        viewModel.submitPassword()
        passwords.steps shouldBe emptyList()
        viewModel.state().error shouldBe DeleteAccountError.NeedsConnection
        viewModel.state().step shouldBe DeleteAccountStep.Password
    }

    @Test
    fun aRecentSignInRequiredAtTheAuthUserShowsSignInAgain() {
        server.authAnswer = DeletionAnswer.RecentSignInRequired
        val viewModel = viewModel().atPasswordPrompt()
        viewModel.passwordChanged(PASSWORD)
        viewModel.submitPassword()
        viewModel.state() shouldBe
            DeleteAccountUiState(
                step = DeleteAccountStep.Password,
                password = PASSWORD,
                error = DeleteAccountError.SignInAgain,
            )
    }

    @Test
    fun anOwnerWhoGainsMembersAfterTheConfirmIsSentToTransferFirstWithTheFormEmptied() {
        val viewModel = viewModel().atPasswordPrompt()
        viewModel.passwordChanged(PASSWORD)
        server.facts = ownerWithMembers
        server.othersStay = true
        viewModel.submitPassword()
        viewModel.state() shouldBe DeleteAccountUiState(step = DeleteAccountStep.TransferFirst)
    }

    @Test
    fun aSecondTapWhileTheDeletionRunsIsIgnoredAndCancelDoesNotCloseIt() {
        val gate = CompletableDeferred<Unit>()
        server.gate = gate
        val viewModel = viewModel().atPasswordPrompt()
        viewModel.passwordChanged(PASSWORD)
        viewModel.submitPassword()
        viewModel.state().busy shouldBe true
        viewModel.submitPassword()
        viewModel.confirm()
        viewModel.start()
        viewModel.cancel()
        viewModel.state().busy shouldBe true
        viewModel.state().step shouldBe DeleteAccountStep.Password
        gate.complete(Unit)
        passwords.passwords shouldBe listOf(PASSWORD)
        server.steps shouldBe listOf("deleteUserDoc", "deleteAuthUser")
        viewModel.state() shouldBe DeleteAccountUiState()
    }

    @Test
    fun errorShownSpendsTheError() {
        connectivity.online = false
        val viewModel = viewModel()
        viewModel.start()
        viewModel.errorShown()
        viewModel.state() shouldBe DeleteAccountUiState()
    }
}
