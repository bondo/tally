package dk.bjarkebjarke.tally.account

import dk.bjarkebjarke.tally.domain.account.AccountDeletion
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.account.DeleteAccount
import dk.bjarkebjarke.tally.domain.account.DeletionAnswer
import dk.bjarkebjarke.tally.domain.account.DeletionMarkerLocalUserData
import dk.bjarkebjarke.tally.domain.account.DeletionPhone
import dk.bjarkebjarke.tally.domain.account.OwnLists
import dk.bjarkebjarke.tally.domain.account.Reauthentication
import dk.bjarkebjarke.tally.domain.household.HouseholdDoc
import dk.bjarkebjarke.tally.domain.household.HouseholdFacts
import dk.bjarkebjarke.tally.domain.household.HouseholdStart
import dk.bjarkebjarke.tally.domain.session.GoogleIdToken
import dk.bjarkebjarke.tally.domain.session.PasswordAnswer
import dk.bjarkebjarke.tally.domain.session.PasswordAuthentication
import dk.bjarkebjarke.tally.domain.session.SignOut
import dk.bjarkebjarke.tally.testing.FakeAccountProfiles
import dk.bjarkebjarke.tally.testing.FakeAuthentication
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeDeletionMarker
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import dk.bjarkebjarke.tally.testing.FakeHouseholds
import dk.bjarkebjarke.tally.testing.FakeLocalUserData
import dk.bjarkebjarke.tally.testing.FakePasswordAuthentication
import dk.bjarkebjarke.tally.testing.FakeSessionState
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
    var googleAnswer = DeletionAnswer.Done
    var authAnswer = DeletionAnswer.Done
    var ownLists = OwnLists.Gone

    /** While set, deleting the user doc waits for it (a run in flight). */
    var gate: CompletableDeferred<Unit>? = null

    /** While set, reading the household waits for it (a check in flight). */
    var readGate: CompletableDeferred<Unit>? = null

    override fun signedInUid() = ME

    override suspend fun read(uid: String): HouseholdFacts? {
        readGate?.await()
        return facts
    }

    override suspend fun clear(uid: String) = true

    override suspend fun deleteOwnMember(
        uid: String,
        householdId: String,
    ) = true

    override suspend fun deleteOwnInvites(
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

    override suspend fun unshareOwnLists(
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

    override suspend fun anonymiseOwnItems(
        uid: String,
        householdId: String,
    ) = true

    override suspend fun deleteOwnLists(uid: String) = ownLists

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

// trace: M1-32.5 AUTH-04.1 AUTH-04.2 AUTH-04.4
// trace: M2-49.3.3 AUTH-04.4 AUTH-09.3
// trace: M2-49.3.4 AUTH-04.4 AUTH-09.3
// trace: M2-180.5
// trace: M2-180.6

/** M1-32.5 (AUTH-04, SYNC-03): what the Delete account dialogs show and what each button runs, over fakes. */
@OptIn(ExperimentalCoroutinesApi::class)
class DeleteAccountViewModelTest {
    private val connectivity = FakeConnectivity()
    private val server = Server()
    private val passwords = FakePasswordAuthentication()
    private val credentials = FakeGoogleCredentials()
    private val profiles = FakeAccountProfiles(PASSWORD_ACCOUNT)
    private val marker = FakeDeletionMarker()
    private val session = FakeSessionState(signedIn = true)

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun viewModel(passwords: PasswordAuthentication = this.passwords) =
        DeleteAccountViewModel(
            DeleteAccount(
                connectivity,
                server,
                FakeHouseholds(),
                server,
                Reauthentication(passwords, credentials, server),
                DeletionPhone(
                    SignOut(
                        connectivity,
                        DeletionMarkerLocalUserData(FakeLocalUserData(), marker),
                        FakeAuthentication(),
                        credentials,
                        CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher()),
                    ),
                    marker,
                ),
            ),
            profiles,
            session,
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
    fun aPasswordThatNeedsACodeKeepsThePromptWritesNothingAndKeepsNoMarker() {
        passwords.reauthenticateAnswer = PasswordAnswer.SecondFactorRequired
        val viewModel = viewModel().atPasswordPrompt()
        viewModel.passwordChanged(PASSWORD)
        viewModel.submitPassword()
        server.steps shouldBe emptyList()
        marker.saved shouldBe null
        viewModel.state() shouldBe
            DeleteAccountUiState(step = DeleteAccountStep.Password, password = PASSWORD, secondFactorNeeded = true)
        viewModel.secondFactorShown()
        viewModel.state().secondFactorNeeded shouldBe false
    }

    @Test
    fun theCodeAcceptedRunsTheDeletionFromItsFirstWriteOnWithTheMarkerAndNoSignInAgain() {
        passwords.reauthenticateAnswer = PasswordAnswer.SecondFactorRequired
        val viewModel = viewModel().atPasswordPrompt()
        viewModel.passwordChanged(PASSWORD)
        viewModel.submitPassword()
        viewModel.secondFactorShown()
        server.steps.clear()
        viewModel.secondFactorDone()
        server.steps shouldBe listOf("deleteUserDoc", "deleteAuthUser")
        passwords.steps shouldBe listOf("reauthenticate")
        viewModel.state() shouldBe DeleteAccountUiState()
    }

    @Test
    fun afterTheCodeAFailedRunKeepsTheMarkerAndTheDialogForARunAgain() {
        passwords.reauthenticateAnswer = PasswordAnswer.SecondFactorRequired
        server.authAnswer = DeletionAnswer.RecentSignInRequired
        val viewModel = viewModel().atPasswordPrompt()
        viewModel.passwordChanged(PASSWORD)
        viewModel.submitPassword()
        viewModel.secondFactorShown()
        viewModel.secondFactorDone()
        marker.saved shouldBe ME
        viewModel.state() shouldBe
            DeleteAccountUiState(
                step = DeleteAccountStep.Password,
                hasFailed = true,
                password = PASSWORD,
                error = DeleteAccountError.SignInAgain,
                finishesAtNextStart = true,
            )
    }

    @Test
    fun anExpiredCodeEndsTheDeletionWithItsOwnMessageAndWritesNothing() {
        passwords.reauthenticateAnswer = PasswordAnswer.SecondFactorRequired
        val viewModel = viewModel().atPasswordPrompt()
        viewModel.passwordChanged(PASSWORD)
        viewModel.submitPassword()
        viewModel.secondFactorShown()
        viewModel.secondFactorExpired()
        server.steps shouldBe emptyList()
        marker.saved shouldBe null
        viewModel.state() shouldBe
            DeleteAccountUiState(
                step = DeleteAccountStep.Password,
                hasFailed = true,
                password = PASSWORD,
                error = DeleteAccountError.SecondFactorExpired,
            )
    }

    @Test
    fun withNoCodeStepAcceptedChangesNothingAndAnExpiryOnlyShowsItsMessage() {
        val viewModel = viewModel()
        viewModel.secondFactorDone()
        viewModel.state() shouldBe DeleteAccountUiState()
        viewModel.secondFactorExpired()
        viewModel.state() shouldBe DeleteAccountUiState(error = DeleteAccountError.SecondFactorExpired)
        server.steps shouldBe emptyList()
        passwords.steps shouldBe emptyList()
        marker.saved shouldBe null
    }

    @Test
    fun theCodeIsAcceptedOnceAndAnExpiryWhileTheRunGoesOnChangesNothing() {
        passwords.reauthenticateAnswer = PasswordAnswer.SecondFactorRequired
        val viewModel = viewModel().atPasswordPrompt()
        viewModel.passwordChanged(PASSWORD)
        viewModel.submitPassword()
        viewModel.secondFactorShown()
        server.gate = CompletableDeferred()
        viewModel.secondFactorDone()
        viewModel.secondFactorDone()
        viewModel.secondFactorExpired()
        server.steps shouldBe listOf("deleteUserDoc")
        viewModel.state().busy shouldBe true
        viewModel.state().deleting shouldBe true
        viewModel.state().error shouldBe null
        server.gate?.complete(Unit)
    }

    // trace: M2-316 AUTH-04.4
    @Test
    fun theDialogSaysItDeletesOnlyOnceTheSignInHasPassed() {
        val signIn = CompletableDeferred<Unit>()
        val gated =
            object : PasswordAuthentication by passwords {
                override suspend fun reauthenticate(password: String): PasswordAnswer {
                    signIn.await()
                    return passwords.reauthenticate(password)
                }
            }
        server.gate = CompletableDeferred()
        val viewModel = viewModel(gated).atPasswordPrompt()
        viewModel.passwordChanged(PASSWORD)
        viewModel.submitPassword()
        (viewModel.state().busy to viewModel.state().deleting) shouldBe (true to false)
        signIn.complete(Unit)
        (viewModel.state().busy to viewModel.state().deleting) shouldBe (true to true)
        server.gate?.complete(Unit)
    }

    @Test
    fun aDismissedDialogForgetsTheCodeStep() {
        passwords.reauthenticateAnswer = PasswordAnswer.SecondFactorRequired
        val viewModel = viewModel().atPasswordPrompt()
        viewModel.passwordChanged(PASSWORD)
        viewModel.submitPassword()
        viewModel.cancel()
        viewModel.secondFactorDone()
        server.steps shouldBe emptyList()
        viewModel.state() shouldBe DeleteAccountUiState()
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
    fun aFailedRunLeavesTheDialogOpenWithFailedAndRunsAgain() {
        server.userDocDeleted = false
        val viewModel = viewModel().atPasswordPrompt()
        viewModel.passwordChanged(PASSWORD)
        viewModel.submitPassword()
        viewModel.state() shouldBe
            DeleteAccountUiState(
                step = DeleteAccountStep.Password,
                hasFailed = true,
                password = PASSWORD,
                error = DeleteAccountError.Failed,
                finishesAtNextStart = true,
            )
        server.userDocDeleted = true
        viewModel.submitPassword()
        viewModel.state() shouldBe DeleteAccountUiState()
    }

    /** trace: M2-162 (#787): the prompt's note stays away once an error showed there, until the dialog closes. */
    @Test
    fun anErrorAtThePasswordPromptIsRememberedWhileTypingAndForgottenOnCancel() {
        server.userDocDeleted = false
        val viewModel = viewModel().atPasswordPrompt()
        viewModel.state().hasFailed shouldBe false
        viewModel.passwordChanged(PASSWORD)
        viewModel.submitPassword()
        viewModel.passwordChanged("x")
        viewModel.state().error shouldBe null
        viewModel.state().hasFailed shouldBe true
        viewModel.cancel()
        viewModel.atPasswordPrompt().state().hasFailed shouldBe false
    }

    private fun googleConfirm(): DeleteAccountViewModel {
        profiles.profile = GOOGLE_ACCOUNT
        return viewModel().also {
            it.start()
            it.confirm()
        }
    }

    @Test
    fun theWrongGoogleAccountShowsItsMessageOnTheConfirmAndRunsAgain() {
        server.googleAnswer = DeletionAnswer.Refused
        val viewModel = googleConfirm()
        viewModel.state() shouldBe
            DeleteAccountUiState(step = DeleteAccountStep.Confirm, error = DeleteAccountError.WrongAccount)
        server.steps shouldBe listOf("reauthenticateWithGoogle")
        server.googleAnswer = DeletionAnswer.Done
        viewModel.confirm()
        viewModel.state() shouldBe DeleteAccountUiState()
    }

    // trace: M2-134 AUTH-04.4 AUTH-09.3
    @Test
    fun aGoogleAccountThatNeedsACodeWritesNothingUntilTheCodeIsAccepted() {
        server.googleAnswer = DeletionAnswer.SecondFactorRequired
        val viewModel = googleConfirm()
        viewModel.state() shouldBe
            DeleteAccountUiState(step = DeleteAccountStep.Confirm, secondFactorNeeded = true)
        server.steps shouldBe listOf("reauthenticateWithGoogle")
        viewModel.secondFactorShown()
        viewModel.secondFactorDone()
        server.steps shouldBe listOf("reauthenticateWithGoogle", "deleteUserDoc", "deleteAuthUser")
        viewModel.state() shouldBe DeleteAccountUiState()
    }

    // trace: M2-134 AUTH-04.4 AUTH-09.3
    @Test
    fun aGoogleCodeStepThatExpiredSaysSoOnTheConfirmAndDeletesNothing() {
        server.googleAnswer = DeletionAnswer.SecondFactorRequired
        val viewModel = googleConfirm()
        viewModel.secondFactorShown()
        viewModel.secondFactorExpired()
        viewModel.state() shouldBe
            DeleteAccountUiState(step = DeleteAccountStep.Confirm, error = DeleteAccountError.SecondFactorExpired)
        viewModel.secondFactorDone()
        server.steps shouldBe listOf("reauthenticateWithGoogle")
    }

    @Test
    fun aClosedPickerShowsNoMessageAndRunsAgain() {
        credentials.answer = GoogleIdToken.Cancelled
        val viewModel = googleConfirm()
        viewModel.state() shouldBe DeleteAccountUiState(step = DeleteAccountStep.Confirm)
        server.steps shouldBe emptyList()
        credentials.answer = GoogleIdToken.Picked("token")
        viewModel.confirm()
        viewModel.state() shouldBe DeleteAccountUiState()
    }

    @Test
    fun aPhoneWithNoGoogleAccountShowsFailedWithNothingToFinish() {
        credentials.answer = GoogleIdToken.NoAccount
        googleConfirm().state() shouldBe
            DeleteAccountUiState(step = DeleteAccountStep.Confirm, error = DeleteAccountError.Failed)
    }

    @Test
    fun tooManyAttemptsShowsItsMessageAtThePasswordPrompt() {
        passwords.reauthenticateAnswer = PasswordAnswer.TooManyAttempts
        val viewModel = viewModel().atPasswordPrompt()
        viewModel.passwordChanged(PASSWORD)
        viewModel.submitPassword()
        viewModel.state() shouldBe
            DeleteAccountUiState(
                step = DeleteAccountStep.Password,
                hasFailed = true,
                password = PASSWORD,
                error = DeleteAccountError.TooManyAttempts,
            )
    }

    @Test
    fun aStaleSignInAfterTheWritesAsksToSignInAgainAndFinishesAtTheNextStart() {
        server.authAnswer = DeletionAnswer.RecentSignInRequired
        val viewModel = googleConfirm()
        viewModel.state() shouldBe
            DeleteAccountUiState(
                step = DeleteAccountStep.Confirm,
                error = DeleteAccountError.SignInAgain,
                finishesAtNextStart = true,
            )
        server.authAnswer = DeletionAnswer.Done
        viewModel.confirm()
        viewModel.state() shouldBe DeleteAccountUiState()
    }

    @Test
    fun noConnectionAfterTheConfirmSaysTheDeletionFinishesAtTheNextStart() {
        server.authAnswer = DeletionAnswer.NoConnection
        googleConfirm().state() shouldBe
            DeleteAccountUiState(
                step = DeleteAccountStep.Confirm,
                error = DeleteAccountError.NeedsConnection,
                finishesAtNextStart = true,
            )
    }

    @Test
    fun aFailureBeforeAnyWriteDoesNotPromiseTheNextStart() {
        profiles.profile = GOOGLE_ACCOUNT
        val viewModel = viewModel()
        viewModel.start()
        server.facts = null
        viewModel.confirm()
        viewModel.state() shouldBe
            DeleteAccountUiState(step = DeleteAccountStep.Confirm, error = DeleteAccountError.Failed)
    }

    @Test
    fun aRunAgainThatWritesNothingWhileAnEarlierMarkerStaysKeepsTheNextStartMessage() {
        server.userDocDeleted = false
        val viewModel = googleConfirm()
        server.facts = null
        viewModel.confirm()
        viewModel.state().error shouldBe DeleteAccountError.Failed
        viewModel.state().finishesAtNextStart shouldBe true
    }

    @Test
    fun thePasswordIsShownAndHiddenAndHiddenAgainWhenTheDialogCloses() {
        val viewModel = viewModel().atPasswordPrompt()
        viewModel.state().passwordShown shouldBe false
        viewModel.togglePasswordShown()
        viewModel.state().passwordShown shouldBe true
        viewModel.togglePasswordShown()
        viewModel.state().passwordShown shouldBe false
        viewModel.togglePasswordShown()
        viewModel.cancel()
        viewModel.state() shouldBe DeleteAccountUiState()
    }

    @Test
    fun confirmOutsideTheConfirmDialogRunsNothing() {
        profiles.profile = GOOGLE_ACCOUNT
        val viewModel = viewModel()
        viewModel.confirm()
        server.facts = ownerWithMembers
        server.othersStay = true
        viewModel.start()
        viewModel.confirm()
        viewModel.state() shouldBe DeleteAccountUiState(step = DeleteAccountStep.TransferFirst)
        credentials.steps shouldBe emptyList()
        server.steps shouldBe emptyList()
    }

    // trace: M2-191 AUTH-04.4
    @Test
    fun submittingThePasswordOutsideItsPromptRunsNothing() {
        profiles.profile = GOOGLE_ACCOUNT
        val viewModel = viewModel()
        viewModel.submitPassword()
        viewModel.start()
        viewModel.submitPassword()
        viewModel.state() shouldBe DeleteAccountUiState(step = DeleteAccountStep.Confirm)
        passwords.steps shouldBe emptyList()
        server.steps shouldBe emptyList()
    }

    @Test
    fun aPasswordEditedWhileTheRunGoesOnIsNotMarkedWrong() {
        val gate = CompletableDeferred<Unit>()
        passwords.reauthenticateAnswer = PasswordAnswer.Refused
        val gated =
            object : PasswordAuthentication by passwords {
                override suspend fun reauthenticate(password: String): PasswordAnswer {
                    gate.await()
                    return passwords.reauthenticate(password)
                }
            }
        val viewModel = viewModel(gated).atPasswordPrompt()
        viewModel.passwordChanged(PASSWORD)
        viewModel.submitPassword()
        viewModel.passwordChanged("$PASSWORD!")
        gate.complete(Unit)
        viewModel.state() shouldBe
            DeleteAccountUiState(step = DeleteAccountStep.Password, password = "$PASSWORD!")
    }

    private fun signOutBySession() {
        session.signedIn = false
        session.signedIn = true // the next account
    }

    @Test
    fun aSignOutEmptiesTheTransferFirstDialog() {
        server.facts = ownerWithMembers
        server.othersStay = true
        val model = viewModel().also { it.start() }
        model.state().step shouldBe DeleteAccountStep.TransferFirst
        signOutBySession()
        model.state() shouldBe DeleteAccountUiState()
    }

    @Test
    fun aSignOutEmptiesTheConfirm() {
        val model = viewModel().also { it.start() }
        model.state().step shouldBe DeleteAccountStep.Confirm
        signOutBySession()
        model.state() shouldBe DeleteAccountUiState()
    }

    @Test
    fun aSignOutEmptiesThePasswordPromptAndTheTypedPassword() {
        val model = viewModel().atPasswordPrompt()
        model.passwordChanged(PASSWORD)
        model.togglePasswordShown()
        signOutBySession()
        model.state() shouldBe DeleteAccountUiState()
    }

    @Test
    fun whileSignedInTheDialogStays() {
        session.signedIn = null
        val model = viewModel().atPasswordPrompt()
        model.passwordChanged(PASSWORD)
        session.signedIn = true
        model.state().password shouldBe PASSWORD
    }

    @Test
    fun aCheckThatAnswersAfterASignOutOpensNoDialog() {
        val gate = CompletableDeferred<Unit>()
        server.readGate = gate
        val model = viewModel().also { it.start() }
        signOutBySession()
        gate.complete(Unit)
        model.state() shouldBe DeleteAccountUiState()
    }

    @Test
    fun aRunThatEndsAfterASignOutShowsNothingButStillRuns() {
        val gate = CompletableDeferred<Unit>()
        server.gate = gate
        server.authAnswer = DeletionAnswer.Failed
        val model = viewModel().atPasswordPrompt()
        model.passwordChanged(PASSWORD)
        model.submitPassword()
        signOutBySession()
        gate.complete(Unit)
        model.state() shouldBe DeleteAccountUiState()
        server.steps.last() shouldBe "deleteAuthUser"
    }

    @Test
    fun aSignOutForgetsTheCodeStepThatWasWaitedFor() {
        passwords.reauthenticateAnswer = PasswordAnswer.SecondFactorRequired
        val model = viewModel().atPasswordPrompt()
        model.passwordChanged(PASSWORD)
        model.submitPassword()
        model.secondFactorShown()
        signOutBySession()
        model.secondFactorDone()
        server.steps shouldBe emptyList()
        model.state() shouldBe DeleteAccountUiState()
    }

    @Test
    fun leavingAccountForgetsAnAnsweredCheck() {
        val model = viewModel().also { it.start() }
        model.closed()
        model.state() shouldBe DeleteAccountUiState()
    }

    @Test
    fun leavingAccountKeepsThePasswordPrompt() {
        val model = viewModel().atPasswordPrompt()
        model.passwordChanged(PASSWORD)
        model.closed()
        model.state() shouldBe DeleteAccountUiState(step = DeleteAccountStep.Password, password = PASSWORD)
    }

    @Test
    fun leavingAccountKeepsAGoogleRunAndItsCodeStep() {
        profiles.profile = GOOGLE_ACCOUNT
        server.googleAnswer = DeletionAnswer.SecondFactorRequired
        val model = viewModel().also { it.start() }
        model.confirm()
        model.secondFactorShown()
        model.closed()
        model.state() shouldBe DeleteAccountUiState(step = DeleteAccountStep.Confirm)
    }

    @Test
    fun leavingAccountKeepsAGoogleRunThatStillGoesOn() {
        server.gate = CompletableDeferred()
        val model = googleConfirm()
        model.closed()
        model.state() shouldBe
            DeleteAccountUiState(step = DeleteAccountStep.Confirm, busy = true, deleting = true)
    }
}
