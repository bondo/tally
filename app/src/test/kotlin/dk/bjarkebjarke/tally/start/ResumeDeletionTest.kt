package dk.bjarkebjarke.tally.start

import dk.bjarkebjarke.tally.account.DeleteAccountError
import dk.bjarkebjarke.tally.account.DeleteAccountStep
import dk.bjarkebjarke.tally.account.DeleteAccountUiState
import dk.bjarkebjarke.tally.domain.account.AccountDeletion
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.account.DeleteAccount
import dk.bjarkebjarke.tally.domain.account.DeletionAnswer
import dk.bjarkebjarke.tally.domain.account.DeletionMarker
import dk.bjarkebjarke.tally.domain.account.DeletionMarkerLocalUserData
import dk.bjarkebjarke.tally.domain.account.DeletionPhone
import dk.bjarkebjarke.tally.domain.account.OwnLists
import dk.bjarkebjarke.tally.domain.account.Reauthentication
import dk.bjarkebjarke.tally.domain.household.HouseholdDoc
import dk.bjarkebjarke.tally.domain.household.HouseholdFacts
import dk.bjarkebjarke.tally.domain.household.HouseholdStart
import dk.bjarkebjarke.tally.domain.session.GoogleIdToken
import dk.bjarkebjarke.tally.domain.session.PasswordAnswer
import dk.bjarkebjarke.tally.domain.session.SessionState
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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Test

private const val ME = "me"
private const val PASSWORD = "correct horse battery"
private val PASSWORD_ACCOUNT = AccountProfile("Sam", "sam@example.com", hasPassword = true)
private val GOOGLE_ACCOUNT = AccountProfile("Sam", "sam@example.com", hasPassword = false)

/** The server for [ME]: no household unless [facts] says so; the Auth delete answers [authAnswer]. */
private class Server :
    HouseholdStart,
    AccountDeletion {
    val steps = mutableListOf<String>()
    var facts: HouseholdFacts? = HouseholdFacts.NoHousehold
    var othersStay: Boolean? = false
    var authAnswer = DeletionAnswer.Done
    var ownLists = OwnLists.Gone
    var ownListsRuns = 0

    /** What happens while the Auth user is deleted (Firebase signs out then). */
    var duringAuthDelete = {}

    /** While set, deleting the user doc waits for it (a retry in flight). */
    var gate: CompletableDeferred<Unit>? = null

    override fun signedInUid() = ME

    override suspend fun read(uid: String) = facts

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

    var googleAnswer = DeletionAnswer.Done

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

    override suspend fun deleteOwnLists(uid: String) = ownLists.also { ownListsRuns++ }

    override suspend fun deleteUserDoc(uid: String): Boolean {
        steps += "deleteUserDoc"
        gate?.await()
        return true
    }

    override suspend fun deleteAuthUser(): DeletionAnswer {
        steps += "deleteAuthUser"
        duringAuthDelete()
        return authAnswer
    }
}

// trace: M1-32.8 AUTH-04.4
// trace: M2-49.3.4 AUTH-04.4 AUTH-09.3

/** M1-32.8 (AUTH-04): the start finishes a deletion the marker says is unfinished, after the update gate (M2-369). */
@OptIn(ExperimentalCoroutinesApi::class)
class ResumeDeletionTest {
    private val connectivity = FakeConnectivity()
    private val server = Server()
    private val passwords = FakePasswordAuthentication()
    private val credentials = FakeGoogleCredentials()
    private val profiles = FakeAccountProfiles(PASSWORD_ACCOUNT)
    private val marker = FakeDeletionMarker(saved = ME)
    private val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
    private var session: SessionState = FakeSessionState(signedIn = true)

    private fun resume(marker: DeletionMarker = this.marker): ResumeDeletion {
        val deleteAccount =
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
                        scope,
                    ),
                    marker,
                ),
            )
        return ResumeDeletion(deleteAccount, profiles).also { it.begin(scope, session) }
    }

    private fun ResumeDeletion.state() = current.value

    private fun blocked(ui: DeleteAccountUiState) = ResumeState.Blocked(ui)

    private val needsSignIn
        get() = DeletionAnswer.RecentSignInRequired

    @Test
    fun noMarkerIsDoneAtOnceAndWritesNothing() {
        marker.saved = null
        resume().state() shouldBe ResumeState.Done()
        server.steps shouldBe emptyList()
    }

    @Test
    fun aMarkerOfAnotherUidIsDoneAndWritesNothing() {
        marker.saved = "someone-else"
        resume().state() shouldBe ResumeState.Done()
        server.steps shouldBe emptyList()
    }

    @Test
    fun anUnfinishedDeletionIsFinishedWithoutAskingAndIsDone() {
        resume().state() shouldBe ResumeState.Done()
        server.steps shouldBe listOf("deleteUserDoc", "deleteAuthUser")
        marker.saved shouldBe null
    }

    @Test
    fun anOwnerWithOtherMembersGoesOnToTheGatesWithTransferFirst() {
        server.facts = HouseholdFacts.InHousehold("home", true, HouseholdDoc.Live(ME))
        server.othersStay = true
        val resume = resume()
        resume.state() shouldBe ResumeState.Done(transferFirst = true)
        resume.transferFirstSeen()
        resume.state() shouldBe ResumeState.Done(transferFirst = false)
    }

    @Test
    fun aPasswordAccountAsksForItsPasswordWhenFirebaseWantsASignInAgain() {
        server.authAnswer = needsSignIn
        resume().state() shouldBe blocked(DeleteAccountUiState(step = DeleteAccountStep.Password, required = true))
        marker.saved shouldBe ME
    }

    // trace: M3-13.3 AUTH-04.5
    // trace: M3-13.3.1 AUTH-04.5

    /** It did not fail: nothing tries again, each start goes on. */
    @Test
    fun aHistoryTooLongForOneDayGoesOnAtEachStartTillTheListsAreGone() {
        server.ownLists = OwnLists.Waiting
        val nextDay = blocked(DeleteAccountUiState(step = DeleteAccountStep.NextDay, required = true))
        repeat(2) {
            val resume = resume()
            resume.state() shouldBe nextDay
            resume.dismissed()
            resume.confirm()
            resume.state() shouldBe nextDay
        }
        server.ownListsRuns shouldBe 2 // one a start
        server.steps shouldBe emptyList()
        marker.saved shouldBe ME
        server.ownLists = OwnLists.Gone
        resume().state() shouldBe ResumeState.Done()
        server.steps shouldBe listOf("deleteUserDoc", "deleteAuthUser")
    }

    // trace: M3-13.3.1.1 AUTH-04.5
    @Test
    fun whileItGoesOnTheStateSaysSo() {
        server.gate = CompletableDeferred()
        val resume = resume()
        resume.state() shouldBe ResumeState.Deleting
        resume.dismissed()
        resume.confirm()
        resume.state() shouldBe ResumeState.Deleting
        server.gate?.complete(Unit)
        resume.state() shouldBe ResumeState.Done()
    }

    /** The marker is read after the sign-out: its answer does not bring the deletion back on the screen. */
    @Test
    fun aDeletionThatGoesOnOnlyAfterASignOutIsNotShown() {
        val read = CompletableDeferred<Unit>()
        val slow =
            object : DeletionMarker by marker {
                override suspend fun uid() = read.await().let { marker.uid() }
            }
        server.gate = CompletableDeferred()
        val resume = resume(slow)
        resume.state() shouldBe ResumeState.Checking
        signedIn.signedIn = false
        read.complete(Unit)
        server.steps shouldBe listOf("deleteUserDoc")
        resume.state() shouldBe ResumeState.Done()
        server.gate?.complete(Unit)
    }

    @Test
    fun theRightPasswordFinishesTheDeletion() {
        server.authAnswer = needsSignIn
        val resume = resume()
        server.authAnswer = DeletionAnswer.Done
        resume.passwordChanged(PASSWORD)
        resume.submitPassword()
        resume.state() shouldBe ResumeState.Done()
        passwords.passwords shouldBe listOf(PASSWORD)
    }

    /** A two-step account's deletion at the start, at the code step: the password was right and a code follows. */
    private fun ResumeDeletion.atTheCodeStep(): ResumeDeletion {
        passwords.reauthenticateAnswer = PasswordAnswer.SecondFactorRequired
        passwordChanged(PASSWORD)
        submitPassword()
        secondFactorShown()
        server.steps.clear()
        return this
    }

    @Test
    fun theCodeAcceptedFinishesTheDeletionWithoutASignInAgain() {
        server.authAnswer = needsSignIn
        val resume = resume()
        resume.atTheCodeStep()
        server.authAnswer = DeletionAnswer.Done
        resume.secondFactorDone()
        resume.state() shouldBe ResumeState.Done()
        server.steps shouldBe listOf("deleteUserDoc", "deleteAuthUser")
        passwords.steps shouldBe listOf("reauthenticate")
        marker.saved shouldBe null
    }

    @Test
    fun aFailedRunAfterTheCodeKeepsThePromptWithItsErrorAndTheMarker() {
        server.authAnswer = needsSignIn
        val resume = resume()
        resume.atTheCodeStep()
        server.authAnswer = DeletionAnswer.NoConnection
        resume.secondFactorDone()
        resume.state() shouldBe
            blocked(
                DeleteAccountUiState(
                    step = DeleteAccountStep.Password,
                    hasFailed = true,
                    password = PASSWORD,
                    required = true,
                    error = DeleteAccountError.NeedsConnection,
                    finishesAtNextStart = true,
                ),
            )
        marker.saved shouldBe ME
    }

    @Test
    fun anExpiredCodeShowsItsMessageAndThePromptStays() {
        server.authAnswer = needsSignIn
        val resume = resume()
        resume.atTheCodeStep()
        resume.secondFactorExpired()
        resume.state() shouldBe
            blocked(
                DeleteAccountUiState(
                    step = DeleteAccountStep.Password,
                    hasFailed = true,
                    password = PASSWORD,
                    required = true,
                    error = DeleteAccountError.SecondFactorExpired,
                ),
            )
        server.steps shouldBe emptyList()
    }

    @Test
    fun withNoCodeStepAcceptedChangesNothingAndAnExpiryOnlyShowsItsMessage() {
        server.authAnswer = needsSignIn
        val resume = resume()
        val before = resume.state()
        server.steps.clear()
        resume.secondFactorDone()
        resume.state() shouldBe before
        resume.secondFactorExpired()
        val expired =
            (before as ResumeState.Blocked).ui.copy(error = DeleteAccountError.SecondFactorExpired, hasFailed = true)
        resume.state() shouldBe blocked(expired)
        server.steps shouldBe emptyList()
    }

    @Test
    fun theCodeIsAcceptedOnceAndAnExpiryWhileItRunsChangesNothing() {
        server.authAnswer = needsSignIn
        val resume = resume()
        resume.atTheCodeStep()
        server.gate = CompletableDeferred()
        resume.secondFactorDone()
        resume.secondFactorDone()
        resume.secondFactorExpired()
        server.steps shouldBe listOf("deleteUserDoc")
        (resume.state() as ResumeState.Blocked).ui.busy shouldBe true
        (resume.state() as ResumeState.Blocked).ui.error shouldBe null
        server.gate?.complete(Unit)
    }

    @Test
    fun aWrongPasswordMarksItsFieldAndTheDialogStays() {
        server.authAnswer = needsSignIn
        val resume = resume()
        passwords.reauthenticateAnswer = PasswordAnswer.Refused
        resume.passwordChanged(PASSWORD)
        resume.submitPassword()
        resume.state() shouldBe
            blocked(
                DeleteAccountUiState(
                    step = DeleteAccountStep.Password,
                    password = PASSWORD,
                    passwordWrong = true,
                    required = true,
                ),
            )
    }

    @Test
    fun theDialogCannotBeCancelledAtThePasswordPrompt() {
        server.authAnswer = needsSignIn
        val resume = resume()
        val before = resume.state()
        resume.dismissed()
        resume.state() shouldBe before
    }

    @Test
    fun aGoogleAccountConfirmsThenThePickerFinishesTheDeletion() {
        profiles.profile = GOOGLE_ACCOUNT
        server.authAnswer = needsSignIn
        val resume = resume()
        resume.state() shouldBe blocked(DeleteAccountUiState(step = DeleteAccountStep.Confirm, required = true))
        server.authAnswer = DeletionAnswer.Done
        resume.confirm()
        resume.state() shouldBe ResumeState.Done()
        server.steps.first() shouldBe "deleteUserDoc"
        server.steps.contains("reauthenticateWithGoogle") shouldBe true
    }

    // trace: M2-134 AUTH-04.4 AUTH-09.3
    @Test
    fun aGoogleAccountThatNeedsACodeFinishesTheDeletionOnceItIsAccepted() {
        profiles.profile = GOOGLE_ACCOUNT
        server.authAnswer = needsSignIn
        val resume = resume()
        server.googleAnswer = DeletionAnswer.SecondFactorRequired
        server.steps.clear()
        resume.confirm()
        server.steps shouldBe listOf("reauthenticateWithGoogle")
        resume.secondFactorShown()
        server.authAnswer = DeletionAnswer.Done
        resume.secondFactorDone()
        resume.state() shouldBe ResumeState.Done()
    }

    @Test
    fun aClosedPickerKeepsTheConfirm() {
        profiles.profile = GOOGLE_ACCOUNT
        server.authAnswer = needsSignIn
        val resume = resume()
        credentials.answer = GoogleIdToken.Cancelled
        resume.confirm()
        resume.state() shouldBe blocked(DeleteAccountUiState(step = DeleteAccountStep.Confirm, required = true))
    }

    @Test
    fun offlineShowsNeedsConnectionAndTheMessageThatItFinishesAtTheNextStartUntilARetry() {
        connectivity.online = false
        val resume = resume()
        val offline =
            blocked(
                DeleteAccountUiState(
                    error = DeleteAccountError.NeedsConnection,
                    finishesAtNextStart = true,
                    required = true,
                ),
            )
        resume.state() shouldBe offline
        resume.dismissed()
        resume.state() shouldBe offline
        connectivity.online = true
        resume.dismissed()
        resume.state() shouldBe ResumeState.Done()
    }

    @Test
    fun aFailedStepShowsFailedAndARetryRunsAgain() {
        server.authAnswer = DeletionAnswer.Failed
        val resume = resume()
        resume.state() shouldBe
            blocked(
                DeleteAccountUiState(error = DeleteAccountError.Failed, finishesAtNextStart = true, required = true),
            )
        server.authAnswer = DeletionAnswer.Done
        resume.dismissed()
        resume.state() shouldBe ResumeState.Done()
    }

    /** trace: M2-162 (#787): an error of the start's own dialog is no failure of the password prompt after it. */
    @Test
    fun theStartsErrorDialogIsNoFailureOfThePasswordPrompt() {
        server.authAnswer = DeletionAnswer.Failed
        val resume = resume()
        server.authAnswer = needsSignIn
        resume.dismissed()
        val ui = (resume.state() as ResumeState.Blocked).ui
        ui.step shouldBe DeleteAccountStep.Password
        ui.hasFailed shouldBe false
    }

    /** R1-04 of #711: the error dialog stays, with its button disabled, while the retry runs. */
    @Test
    fun theErrorStaysWithABusyStateWhileARetryRuns() {
        server.authAnswer = DeletionAnswer.Failed
        val resume = resume()
        val failed =
            DeleteAccountUiState(error = DeleteAccountError.Failed, finishesAtNextStart = true, required = true)
        resume.state() shouldBe blocked(failed)
        server.authAnswer = DeletionAnswer.Done
        server.gate = CompletableDeferred()
        resume.dismissed()
        resume.state() shouldBe blocked(failed.copy(busy = true, deleting = true))
        resume.dismissed()
        resume.state() shouldBe blocked(failed.copy(busy = true, deleting = true))
        server.gate?.complete(Unit)
        resume.state() shouldBe ResumeState.Done()
    }

    private fun ResumeDeletion.ui() = (state() as ResumeState.Blocked).ui

    // trace: M2-191 AUTH-04.4
    @Test
    fun aFirebaseSignInWantedAgainAfterThePasswordAsksForItAgainWithNoError() {
        server.authAnswer = needsSignIn
        val resume = resume()
        resume.passwordChanged(PASSWORD)
        resume.submitPassword()
        resume.ui() shouldBe
            DeleteAccountUiState(step = DeleteAccountStep.Password, password = PASSWORD, required = true)
        marker.saved shouldBe ME
    }

    @Test
    fun aFailedRunAtThePromptShowsItsErrorThereAndCanBeSubmittedAgain() {
        server.authAnswer = needsSignIn
        val resume = resume()
        passwords.reauthenticateAnswer = PasswordAnswer.TooManyAttempts
        resume.passwordChanged(PASSWORD)
        resume.submitPassword()
        resume.ui() shouldBe
            DeleteAccountUiState(
                step = DeleteAccountStep.Password,
                password = PASSWORD,
                required = true,
                error = DeleteAccountError.TooManyAttempts,
                finishesAtNextStart = true,
                hasFailed = true,
            )
        passwords.reauthenticateAnswer = PasswordAnswer.Done
        server.authAnswer = DeletionAnswer.Done
        resume.submitPassword()
        resume.state() shouldBe ResumeState.Done()
    }

    @Test
    fun atThePromptAWrongPasswordMarkIsClearedByTypingAndTheTextCanBeShown() {
        server.authAnswer = needsSignIn
        val resume = resume()
        passwords.reauthenticateAnswer = PasswordAnswer.Refused
        resume.passwordChanged(PASSWORD)
        resume.submitPassword()
        resume.passwordChanged("x")
        resume.ui().passwordWrong shouldBe false
        resume.togglePasswordShown()
        resume.ui().passwordShown shouldBe true
        resume.togglePasswordShown()
        resume.ui().passwordShown shouldBe false
    }

    @Test
    fun eachButtonActsOnItsOwnStepOnly() {
        server.authAnswer = needsSignIn
        val password = resume()
        password.confirm()
        server.steps.contains("reauthenticateWithGoogle") shouldBe false
        profiles.profile = GOOGLE_ACCOUNT
        val google = resume()
        google.submitPassword()
        passwords.steps shouldBe emptyList()
    }

    @Test
    fun theCodeStepFlagIsSpentOnceItIsShown() {
        server.authAnswer = needsSignIn
        val resume = resume()
        passwords.reauthenticateAnswer = PasswordAnswer.SecondFactorRequired
        resume.passwordChanged(PASSWORD)
        resume.submitPassword()
        resume.ui().secondFactorNeeded shouldBe true
        resume.secondFactorShown()
        resume.ui().secondFactorNeeded shouldBe false
    }

    @Test
    fun aDoneStartIgnoresEveryButtonAndCodeAnswer() {
        val resume = resume()
        server.steps.clear()
        resume.dismissed()
        resume.confirm()
        resume.passwordChanged(PASSWORD)
        resume.submitPassword()
        resume.togglePasswordShown()
        resume.secondFactorShown()
        resume.secondFactorDone()
        resume.secondFactorExpired()
        resume.state() shouldBe ResumeState.Done()
        server.steps shouldBe emptyList()
        passwords.steps shouldBe emptyList()
    }

    @Test
    fun whileARunGoesOnASecondTapIsIgnoredAndWhatIsTypedIsKept() {
        server.authAnswer = needsSignIn
        val resume = resume()
        server.authAnswer = DeletionAnswer.Failed
        server.gate = CompletableDeferred()
        server.steps.clear()
        resume.passwordChanged(PASSWORD)
        resume.submitPassword()
        resume.submitPassword()
        resume.passwordChanged("$PASSWORD!")
        server.gate?.complete(Unit)
        server.steps shouldBe listOf("deleteUserDoc", "deleteAuthUser")
        resume.ui().password shouldBe "$PASSWORD!"
        resume.ui().busy shouldBe false
    }

    @Test
    fun typingANewPasswordClearsTheOldErrorAsOnAccount() {
        server.authAnswer = needsSignIn
        val resume = resume()
        passwords.reauthenticateAnswer = PasswordAnswer.TooManyAttempts
        resume.passwordChanged(PASSWORD)
        resume.submitPassword()
        resume.passwordChanged("x")
        resume.ui().error shouldBe null
        resume.ui().hasFailed shouldBe true
        resume.ui().finishesAtNextStart shouldBe true
    }

    /** The confirm is the picker's: the start does not ask the account's method a second time. */
    @Test
    fun theStartsConfirmOpensThePickerEvenIfTheAccountHasGainedAPassword() {
        profiles.profile = GOOGLE_ACCOUNT
        server.authAnswer = needsSignIn
        val resume = resume()
        profiles.profile = PASSWORD_ACCOUNT
        server.authAnswer = DeletionAnswer.Done
        resume.confirm()
        resume.state() shouldBe ResumeState.Done()
        server.steps.contains("reauthenticateWithGoogle") shouldBe true
    }

    // trace: M2-180.7
    private val signedIn get() = session as FakeSessionState

    @Test
    fun aSignOutAtThePasswordPromptEndsItWithTheTypedPassword() {
        server.authAnswer = needsSignIn
        val resume = resume()
        resume.passwordChanged(PASSWORD)
        signedIn.signedIn = false
        resume.state() shouldBe ResumeState.Done()
        server.steps.clear()
        resume.submitPassword()
        signedIn.signedIn = true
        resume.state() shouldBe ResumeState.Done()
        server.steps shouldBe emptyList()
        passwords.steps shouldBe emptyList()
    }

    @Test
    fun aSignOutEndsTheGoogleConfirmAndTheErrorDialog() {
        profiles.profile = GOOGLE_ACCOUNT
        server.authAnswer = needsSignIn
        val confirm = resume()
        confirm.state() shouldBe blocked(DeleteAccountUiState(step = DeleteAccountStep.Confirm, required = true))
        signedIn.signedIn = false
        confirm.state() shouldBe ResumeState.Done()

        session = FakeSessionState(signedIn = true)
        connectivity.online = false
        val offline = resume()
        offline.ui().error shouldBe DeleteAccountError.NeedsConnection
        signedIn.signedIn = false
        offline.state() shouldBe ResumeState.Done()
    }

    @Test
    fun aSignOutAtTheCodeStepLeavesALateCodeAnswerNothingToDo() {
        server.authAnswer = needsSignIn
        val resume = resume()
        resume.atTheCodeStep()
        signedIn.signedIn = false
        resume.secondFactorDone()
        resume.secondFactorExpired()
        resume.state() shouldBe ResumeState.Done()
        server.steps shouldBe emptyList()
    }

    @Test
    fun theEndOfARunThatASignOutOvertookOpensNoPrompt() {
        server.authAnswer = needsSignIn
        val resume = resume()
        server.authAnswer = DeletionAnswer.Failed
        server.gate = CompletableDeferred()
        resume.passwordChanged(PASSWORD)
        resume.submitPassword()
        signedIn.signedIn = false
        server.gate?.complete(Unit)
        resume.state() shouldBe ResumeState.Done()
    }

    @Test
    fun aSignOutDropsWireframe38() {
        server.facts = HouseholdFacts.InHousehold("home", true, HouseholdDoc.Live(ME))
        server.othersStay = true
        val resume = resume()
        resume.state() shouldBe ResumeState.Done(transferFirst = true)
        signedIn.signedIn = false
        resume.state() shouldBe ResumeState.Done()
    }

    @Test
    fun aSessionThatFailsAtOnceOpensNoPrompt() {
        server.authAnswer = needsSignIn
        session = SessionState { flow { error("no session") } }
        resume().state() shouldBe ResumeState.Done()
    }

    @Test
    fun theSignOutOfTheAuthDeleteItselfStillEndsDoneWithTheMarkerGone() {
        server.duringAuthDelete = { signedIn.signedIn = false }
        resume().state() shouldBe ResumeState.Done()
        marker.saved shouldBe null
    }

    @Test
    fun aSignOutWhileTheDeletionGoesOnLeavesNoPromptWhenTheRunEnds() {
        server.authAnswer = needsSignIn
        server.gate = CompletableDeferred()
        val resume = resume()
        resume.state() shouldBe ResumeState.Deleting
        signedIn.signedIn = false
        resume.state() shouldBe ResumeState.Done()
        server.gate?.complete(Unit)
        resume.state() shouldBe ResumeState.Done()
    }

    @Test
    fun aFailingSessionCountsAsSignedOut() {
        server.authAnswer = needsSignIn
        val fail = CompletableDeferred<Unit>()
        session =
            SessionState {
                flow {
                    emit(true)
                    fail.await()
                    error("no session")
                }
            }
        val resume = resume()
        resume.state() shouldBe blocked(DeleteAccountUiState(step = DeleteAccountStep.Password, required = true))
        fail.complete(Unit)
        resume.state() shouldBe ResumeState.Done()
    }
}
