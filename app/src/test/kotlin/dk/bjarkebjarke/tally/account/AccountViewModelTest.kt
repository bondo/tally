package dk.bjarkebjarke.tally.account

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.account.DeletionMarker
import dk.bjarkebjarke.tally.domain.session.LocalUserData
import dk.bjarkebjarke.tally.domain.session.SignOut
import dk.bjarkebjarke.tally.domain.session.SignOutTiming
import dk.bjarkebjarke.tally.testing.FakeAccountProfiles
import dk.bjarkebjarke.tally.testing.FakeAuthentication
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeCrashReports
import dk.bjarkebjarke.tally.testing.FakeDeletionMarker
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import dk.bjarkebjarke.tally.testing.FakeLocalUserData
import dk.bjarkebjarke.tally.testing.FakeSessionState
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

// trace: M1-25 AUTH-03.1 AUTH-03.2 AUTH-03.3 AUTH-03.4
// trace: M2-49.5.3 AUTH-09.4
// trace: M2-132
// trace: M2-133 AUTH-03.1 AUTH-03.2
// trace: M2-180.5
// trace: M2-180.6
// trace: M2-221
// trace: M2-381.1
// trace: M2-381.2 AUTH-03.1

/** M1-25 (AUTH-03): what the Account view model shows and what "Sign out" does, with fakes. */
@OptIn(ExperimentalCoroutinesApi::class)
class AccountViewModelTest {
    private val steps = mutableListOf<String>()
    private val connectivity = FakeConnectivity()
    private val userData = FakeLocalUserData(steps = steps)
    private val authentication = FakeAuthentication(steps = steps)
    private val credentials = FakeGoogleCredentials(steps = steps)
    private val profile = AccountProfile(name = "Sam Jensen", email = "sam@example.com")

    private val main = UnconfinedTestDispatcher()

    @Before
    fun mainDispatcher() = Dispatchers.setMain(main)

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private val profiles = FakeAccountProfiles(profile)
    private val crashReports = FakeCrashReports()
    private val marker = FakeDeletionMarker()
    private val session = FakeSessionState(signedIn = true)

    private fun signOutSteps(copy: LocalUserData = userData) =
        SignOut(
            connectivity,
            copy,
            authentication,
            credentials,
            CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher()),
            timing = SignOutTiming(timeSource = main.scheduler.timeSource),
        )

    private fun viewModel(
        copy: LocalUserData = userData,
        deletionMarker: DeletionMarker = marker,
        signOut: SignOut = signOutSteps(copy),
    ) = AccountViewModel(
        profiles,
        crashReports,
        signOut,
        idleDeleteAccount(connectivity, marker = deletionMarker),
        session,
    )

    @Test
    fun showsTheSignedInProfileAndNoQuestion() {
        viewModel().uiState.value shouldBe AccountUiState(profile)
    }

    @Test
    fun openingReadsTheAccountSignedInNow() {
        val viewModel = viewModel()
        profiles.profile = AccountProfile("Alex", "alex@example.com")
        viewModel.opened()
        viewModel.uiState.value.profile shouldBe AccountProfile("Alex", "alex@example.com")
    }

    @Test
    fun signOutWithAllChangesSentRunsEveryStepInOrderWithoutAsking() {
        val viewModel = viewModel()
        viewModel.signOut()
        steps shouldBe
            listOf("awaitPendingWrites", "clear", "cleared", "signOut", "clearCredentialState")
        viewModel.uiState.value.question shouldBe null
    }

    @Test
    fun offlineAsksWithTheNoUnsentChangeKnownWordingAndSignsNothingOut() {
        connectivity.online = false
        val viewModel = viewModel()
        viewModel.signOut()
        viewModel.uiState.value.question shouldBe SignOutQuestion.MayNotBeSent
        steps shouldBe emptyList()
    }

    @Test
    fun anUnsentChangeKnownAsksWithTheUnsentWording() {
        connectivity.online = false
        userData.unsentChangesSeen = true
        val viewModel = viewModel()
        viewModel.signOut()
        viewModel.uiState.value.question shouldBe SignOutQuestion.NotSentYet
    }

    @Test
    fun cancelClosesTheQuestionAndSignsNothingOut() {
        connectivity.online = false
        val viewModel = viewModel()
        viewModel.signOut()
        viewModel.cancelSignOut()
        viewModel.uiState.value.question shouldBe null
        steps shouldBe emptyList()
    }

    @Test
    fun signOutAnywayClearsTheCopyAndSignsOut() {
        connectivity.online = false
        val viewModel = viewModel()
        viewModel.signOut()
        viewModel.signOutAnyway()
        viewModel.uiState.value.question shouldBe null
        steps shouldBe listOf("clear", "cleared", "signOut", "clearCredentialState")
    }

    @Test
    fun aCopyThatCannotBeDeletedKeepsTheUserSignedInAndSaysSo() {
        userData.clearFails = true
        val viewModel = viewModel()
        viewModel.signOut()
        viewModel.uiState.value shouldBe AccountUiState(profile, failed = true)
        steps.contains("signOut") shouldBe false
        viewModel.failureShown()
        viewModel.uiState.value.failed shouldBe false
    }

    @Test
    fun signOutIsBusyWhileItRunsAndASecondTapDoesNothing() {
        val gate = CompletableDeferred<Unit>()
        userData.clearGate = gate
        val viewModel = viewModel()
        viewModel.signOut()
        viewModel.uiState.value.signingOut shouldBe true
        viewModel.signOut()
        steps.count { it == "awaitPendingWrites" } shouldBe 1
        gate.complete(Unit)
        viewModel.uiState.value.signingOut shouldBe false
    }

    @Test
    fun crashReportsAreOffAtFirstAndTheSwitchWritesThrough(): Unit =
        runBlocking {
            val viewModel = viewModel()
            viewModel.uiState.value.sendCrashReports shouldBe false
            viewModel.setCrashReports(true)
            viewModel.uiState.value.sendCrashReports shouldBe true
            crashReports.isSending() shouldBe true
            viewModel.setCrashReports(false)
            viewModel.uiState.value.sendCrashReports shouldBe false
            crashReports.isSending() shouldBe false
        }

    @Test
    fun theSwitchShowsTheStoredChoiceAndOpeningReadsItAgain(): Unit =
        runBlocking {
            crashReports.setSending(true)
            val viewModel = viewModel()
            viewModel.uiState.value.sendCrashReports shouldBe true
            crashReports.setSending(false)
            viewModel.opened()
            viewModel.uiState.value.sendCrashReports shouldBe false
        }

    @Test
    fun theSwitchFollowsTheTapBeforeTheChoiceIsStored() {
        val viewModel = viewModel()
        val gate = CompletableDeferred<Unit>()
        crashReports.saveGate = gate

        viewModel.setCrashReports(true)

        viewModel.uiState.value.sendCrashReports shouldBe true
        crashReports.saved shouldBe false
        gate.complete(Unit)
        crashReports.saved shouldBe true
    }

    /** M2-132: the clear turns the choice off before it can fail, and a failed sign-out stays on this screen. */
    @Test
    fun afterAFailedSignOutTheSwitchShowsTheStoredChoice(): Unit =
        runBlocking {
            crashReports.setSending(true)
            userData.clearFails = true
            val viewModel = viewModel()
            val gate = CompletableDeferred<Unit>()
            userData.clearGate = gate
            viewModel.signOut()
            crashReports.setSending(false)
            gate.complete(Unit)
            viewModel.uiState.value shouldBe AccountUiState(profile, failed = true, sendCrashReports = false)
        }

    /** M2-133: signing out cancels an unfinished deletion, so it asks first, also with every change sent. */
    @Test
    fun anUnfinishedDeletionIsAskedAboutOnlineAndOffline() {
        listOf(true, false).forEach { online ->
            connectivity.online = online
            marker.saved = "me"
            val viewModel = viewModel()
            viewModel.signOut()
            viewModel.uiState.value shouldBe AccountUiState(profile, question = SignOutQuestion.DeletionUnfinished)
            steps shouldBe emptyList()
            marker.saved shouldBe "me"
        }
    }

    @Test
    fun aMarkerOfAnotherUserAsksNothing() {
        marker.saved = "other"
        val viewModel = viewModel()
        viewModel.signOut()
        viewModel.uiState.value.question shouldBe null
        steps shouldBe
            listOf("awaitPendingWrites", "clear", "cleared", "signOut", "clearCredentialState")
    }

    @Test
    fun signOutAnywayStaysPossibleWithAnUnfinishedDeletion() {
        marker.saved = "me"
        val viewModel = viewModel()
        viewModel.signOut()
        viewModel.signOutAnyway()
        viewModel.uiState.value.question shouldBe null
        steps shouldBe
            listOf("awaitPendingWrites", "clear", "cleared", "signOut", "clearCredentialState")
    }

    /** "Sign out anyway" answers the deletion only: changes that may not have been sent are still asked about. */
    @Test
    fun anUnsentChangeIsStillAskedAboutAfterTheDeletionQuestion() {
        connectivity.online = false
        userData.unsentChangesSeen = true
        marker.saved = "me"
        val viewModel = viewModel()
        viewModel.signOut()
        viewModel.signOutAnyway()
        viewModel.uiState.value.question shouldBe SignOutQuestion.NotSentYet
        steps shouldBe emptyList()
        viewModel.signOutAnyway()
        viewModel.uiState.value.question shouldBe null
        steps shouldBe listOf("clear", "cleared", "signOut", "clearCredentialState")
    }

    @Test
    fun cancelKeepsTheUnfinishedDeletion() {
        marker.saved = "me"
        val viewModel = viewModel()
        viewModel.signOut()
        viewModel.cancelSignOut()
        viewModel.uiState.value.question shouldBe null
        steps shouldBe emptyList()
        marker.saved shouldBe "me"
    }

    /** M2-49.5.3: each change of the factor is told once on Account, as the message of what it now is. */
    @Test
    fun aChangedFactorIsToldOnceAsOnOrOff() {
        val viewModel = viewModel()
        viewModel.uiState.value.twoStepMessage shouldBe null
        viewModel.twoStepChanged(true)
        viewModel.uiState.value.twoStepMessage shouldBe TwoStepMessage.On
        viewModel.twoStepMessageShown()
        viewModel.uiState.value.twoStepMessage shouldBe null
        viewModel.twoStepChanged(false)
        viewModel.uiState.value.twoStepMessage shouldBe TwoStepMessage.Off
    }

    @Test
    fun aSignOutByTheSessionClosesTheQuestion() {
        connectivity.online = false
        val viewModel = viewModel()
        viewModel.signOut()
        viewModel.uiState.value.question shouldBe SignOutQuestion.MayNotBeSent
        session.signedIn = false
        viewModel.uiState.value.question shouldBe null
        viewModel.uiState.value.signingOut shouldBe false
    }

    @Test
    fun aQuestionThatAnswersAfterASignOutByTheSessionIsDropped() {
        val gate = CompletableDeferred<Unit>()
        val slow =
            object : LocalUserData by userData {
                override suspend fun awaitPendingWrites(): Boolean {
                    gate.await()
                    return false
                }
            }
        val viewModel = viewModel(slow)
        viewModel.signOut()
        session.signedIn = false
        viewModel.uiState.value.signingOut shouldBe false
        gate.complete(Unit)
        viewModel.uiState.value.question shouldBe null
    }

    @Test
    fun aDeletionQuestionStillToComeWhenTheScreenWasLeftIsNotAsked() {
        marker.saved = "me"
        val gate = CompletableDeferred<Unit>()
        val slow =
            object : DeletionMarker by marker {
                override suspend fun uid(): String? {
                    gate.await()
                    return marker.uid()
                }
            }
        val viewModel = viewModel(deletionMarker = slow)
        viewModel.signOut()
        viewModel.cancelSignOut()
        gate.complete(Unit)
        viewModel.uiState.value.question shouldBe null
        viewModel.uiState.value.signingOut shouldBe false
    }

    @Test
    fun aSignOutThatFailsAfterTheScreenWasLeftIsStillTold() {
        val gate = CompletableDeferred<Unit>()
        userData.clearGate = gate
        userData.clearFails = true
        val viewModel = viewModel()
        viewModel.signOut()
        viewModel.cancelSignOut()
        gate.complete(Unit)
        viewModel.uiState.value.failed shouldBe true
        viewModel.uiState.value.signingOut shouldBe false
    }

    @Test
    fun aSignOutByTheSessionDropsTheMessagesNotYetShown() {
        userData.clearFails = true
        val viewModel = viewModel()
        viewModel.signOut()
        viewModel.uiState.value.failed shouldBe true
        viewModel.passwordChanged()
        viewModel.twoStepChanged(on = true)
        session.signedIn = false
        viewModel.uiState.value.passwordChanged shouldBe false
        viewModel.uiState.value.twoStepMessage shouldBe null
        viewModel.uiState.value.failed shouldBe false
    }

    private fun pass(milliseconds: Long) {
        main.scheduler.advanceTimeBy(milliseconds)
        main.scheduler.runCurrent()
    }

    @Test
    fun aSignOutStillRunningAfterFiveSecondsSaysSoUntilItEnds() {
        val gate = CompletableDeferred<Unit>()
        userData.clearGate = gate
        val viewModel = viewModel()
        viewModel.signOut()
        pass(4_999)
        viewModel.uiState.value.takingLong shouldBe false
        pass(1)
        viewModel.uiState.value.takingLong shouldBe true
        gate.complete(Unit)
        viewModel.uiState.value.takingLong shouldBe false
    }

    @Test
    fun aSignOutThatEndsSoonerNeverSaysSo() {
        val viewModel = viewModel()
        viewModel.signOut()
        pass(60_000)
        viewModel.uiState.value.takingLong shouldBe false
    }

    @Test
    fun aSlowSignOutThatFailsStopsSayingSo() {
        val gate = CompletableDeferred<Unit>()
        userData.clearGate = gate
        userData.clearFails = true
        val viewModel = viewModel()
        viewModel.signOut()
        pass(5_000)
        viewModel.uiState.value.takingLong shouldBe true
        gate.complete(Unit)
        viewModel.uiState.value.takingLong shouldBe false
        viewModel.uiState.value.failed shouldBe true
    }

    /** The wait for unsent changes ends in the question at 5 s too: nothing is being signed out then. */
    @Test
    fun aWaitThatEndsInTheQuestionNeverSaysSigningOut() {
        userData.acknowledgeAfterMs = null
        // The marker is read from storage first, so the wait's 5 s start later than the tap's.
        val slow =
            object : DeletionMarker by marker {
                override suspend fun uid(): String? {
                    delay(1)
                    return marker.uid()
                }
            }
        val viewModel = viewModel(deletionMarker = slow)
        val seen = mutableListOf<Boolean>()
        CoroutineScope(main).launch { viewModel.uiState.collect { seen += it.takingLong } }
        viewModel.signOut()
        pass(60_000)
        viewModel.uiState.value.question shouldBe SignOutQuestion.MayNotBeSent
        seen.contains(true) shouldBe false
    }

    @Test
    fun aWaitAndThenAHangingClearSayItFiveSecondsAfterTheTap() {
        userData.acknowledgeAfterMs = 4_000
        userData.clearGate = CompletableDeferred()
        val viewModel = viewModel()
        viewModel.signOut()
        pass(4_999)
        viewModel.uiState.value.takingLong shouldBe false
        pass(1)
        viewModel.uiState.value.takingLong shouldBe true
    }

    /** "Sign out anyway" is a sign-out of its own: its five seconds start at the tap. */
    @Test
    fun signOutAnywayCountsFromItsOwnStart() {
        connectivity.online = false
        val gate = CompletableDeferred<Unit>()
        userData.clearGate = gate
        val viewModel = viewModel()
        viewModel.signOut()
        pass(60_000)
        viewModel.uiState.value.takingLong shouldBe false
        viewModel.signOutAnyway()
        pass(4_999)
        viewModel.uiState.value.takingLong shouldBe false
        pass(1)
        viewModel.uiState.value.takingLong shouldBe true
    }

    /** M2-133: here "Sign out anyway" answers the deletion question, and the clear it starts is told the same way. */
    @Test
    fun signOutAnywayFromTheDeletionQuestionSaysSoToo() {
        marker.saved = "me"
        userData.clearGate = CompletableDeferred()
        val viewModel = viewModel()
        viewModel.signOut()
        viewModel.signOutAnyway()
        pass(5_000)
        viewModel.uiState.value.takingLong shouldBe true
    }

    @Test
    fun afterASignOutByTheSessionNothingSaysSigningOut() {
        val gate = CompletableDeferred<Unit>()
        userData.clearGate = gate
        val viewModel = viewModel()
        viewModel.signOut()
        session.signedIn = false
        pass(60_000)
        viewModel.uiState.value.takingLong shouldBe false
    }

    /** M2-381.2: the first Account goes with its activity; the next one is made while the clear still runs. */
    private fun madeDuringASignOut(
        signOut: SignOut,
        afterMs: Long = 0,
    ): AccountViewModel {
        userData.clearGate = CompletableDeferred()
        val activity = ViewModelStore()
        val factory = viewModelFactory { initializer { viewModel(signOut = signOut) } }
        ViewModelProvider(activity, factory)[AccountViewModel::class.java].signOut()
        pass(afterMs)
        activity.clear()
        return viewModel(signOut = signOut)
    }

    @Test
    fun anAccountMadeWhenTheSignOutHasRunLongSaysSoAtOnce() {
        val again = madeDuringASignOut(signOutSteps(), afterMs = 30_000)
        pass(0)
        again.uiState.value.takingLong shouldBe true
    }

    @Test
    fun anAccountMadeWhenTheSignOutHasRunAWhileWaitsOnlyForTheRestOfTheFiveSeconds() {
        val again = madeDuringASignOut(signOutSteps(), afterMs = 2_000)
        pass(2_999)
        again.uiState.value.takingLong shouldBe false
        pass(1)
        again.uiState.value.takingLong shouldBe true
    }

    /** With nobody signed in, what still runs (step 5, or a deletion's clear) is no sign-out of this Account. */
    @Test
    fun anAccountMadeWithNobodySignedInKeepsSignOutFree() {
        session.signedIn = false
        val again = madeDuringASignOut(signOutSteps())
        again.uiState.value shouldBe AccountUiState(profile)
    }

    @Test
    fun anAccountMadeWhileASignOutRunsDoesNotOfferSignOutAndATapAsksNothing() {
        val signOut = signOutSteps()
        val again = madeDuringASignOut(signOut)
        again.uiState.value.signingOut shouldBe true
        again.signOut()
        again.uiState.value.question shouldBe null
        steps shouldBe listOf("awaitPendingWrites", "clear")
        userData.clearGate?.complete(Unit)
        again.uiState.value shouldBe AccountUiState(profile)
    }

    @Test
    fun anAccountMadeWhileASignOutRunsSaysThatItIsStillGoingOn() {
        val again = madeDuringASignOut(signOutSteps())
        pass(4_999)
        again.uiState.value.takingLong shouldBe false
        pass(1)
        again.uiState.value.takingLong shouldBe true
        userData.clearGate?.complete(Unit)
        again.uiState.value.takingLong shouldBe false
    }

    @Test
    fun anAccountMadeWhileASignOutRunsSaysThatItFailed() {
        userData.clearFails = true
        val again = madeDuringASignOut(signOutSteps())
        userData.clearGate?.complete(Unit)
        again.uiState.value shouldBe AccountUiState(profile, failed = true)
    }

    @Test
    fun anAccountMadeAfterASignOutEndedOffersSignOut() {
        userData.clearFails = true
        val signOut = signOutSteps()
        viewModel(signOut = signOut).signOut()
        viewModel(signOut = signOut).uiState.value shouldBe AccountUiState(profile)
    }
}
