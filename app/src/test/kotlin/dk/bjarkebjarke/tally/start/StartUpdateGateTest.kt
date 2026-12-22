package dk.bjarkebjarke.tally.start

import dk.bjarkebjarke.tally.account.idleDeleteAccount
import dk.bjarkebjarke.tally.domain.config.MinVersionGate
import dk.bjarkebjarke.tally.domain.config.MinVersionRemote
import dk.bjarkebjarke.tally.domain.household.HouseholdDoc
import dk.bjarkebjarke.tally.domain.household.HouseholdFacts
import dk.bjarkebjarke.tally.domain.household.HouseholdNameCopy
import dk.bjarkebjarke.tally.domain.household.HouseholdStart
import dk.bjarkebjarke.tally.domain.household.SelfHealNotices
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import dk.bjarkebjarke.tally.domain.start.HouseholdNotices
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.openlist.SignedOutStart
import dk.bjarkebjarke.tally.testing.FakeAccountProfiles
import dk.bjarkebjarke.tally.testing.FakeEmailVerification
import dk.bjarkebjarke.tally.testing.FakeHouseholdNameStore
import dk.bjarkebjarke.tally.testing.FakeHouseholdNotices
import dk.bjarkebjarke.tally.testing.FakeLists
import dk.bjarkebjarke.tally.testing.FakeMinVersionRemote
import dk.bjarkebjarke.tally.testing.FakeMinVersionStore
import dk.bjarkebjarke.tally.testing.FakeNameState
import dk.bjarkebjarke.tally.testing.FakeSessionState
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

private const val INSTALLED = 27L

/** The server of a member the owner removed: its reads answer once [online] completes. */
private class RemovedMember(
    private val online: CompletableDeferred<Unit>,
) : HouseholdStart by SignedOutStart {
    override fun signedInUid() = "me"

    override suspend fun read(uid: String): HouseholdFacts {
        online.await()
        return HouseholdFacts.InHousehold("home", false, HouseholdDoc.Refused)
    }
}

// trace: M2-45 START-01.3 START-01.4 START-01.5

/**
 * M2-45 (#713): the start does not wait for `config/app`. The real [StartViewModel] and [MinVersionGate] on virtual
 * time, signed in with every later gate passing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class StartUpdateGateTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setMain() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun resetMain() {
        Dispatchers.resetMain()
    }

    private fun TestScope.start(
        remote: MinVersionRemote,
        stored: Long?,
        notices: HouseholdNotices = FakeHouseholdNotices(),
    ): StartViewModel {
        val session = FakeSessionState().apply { signedIn = true }
        val viewModel =
            StartViewModel(
                MinVersionGate(remote, FakeMinVersionStore(stored), INSTALLED),
                session,
                LaterGates(FakeEmailVerification(), FakeNameState(), notices),
                backgroundScope,
                ResumeDeletion(idleDeleteAccount(), FakeAccountProfiles()),
                StartListDeletes(FakeLists("me"), backgroundScope),
            )
        viewModel.uiState.launchIn(backgroundScope)
        runCurrent()
        return viewModel
    }

    /** The regression guard for the network wait. */
    @Test
    fun theStartIsReadyWhileTheConfigReadNeverAnswers() =
        runTest(dispatcher) {
            val viewModel = start(FakeMinVersionRemote.hanging(), stored = INSTALLED)
            viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Home)
            currentTime shouldBe 0L
        }

    @Test
    fun aStoredMinimumAboveTheAppShowsUpdateWhileTheConfigReadNeverAnswers() =
        runTest(dispatcher) {
            val viewModel = start(FakeMinVersionRemote.hanging(), stored = INSTALLED + 1)
            viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Update)
        }

    @Test
    fun aStaleStoredMinimumSwitchesToUpdateWhenTheFetchArrives() =
        runTest(dispatcher) {
            val answer = CompletableDeferred<Result<Long?>>()
            val viewModel = start({ answer.await() }, stored = INSTALLED)
            viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Home)
            answer.complete(Result.success(INSTALLED + 1))
            runCurrent()
            viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Update)
        }

    /** A minimum lowered since the last read lets the app in again, as a successful read always did. */
    @Test
    fun aFetchedMinimumReplacesAHigherStoredOne() =
        runTest(dispatcher) {
            val answer = CompletableDeferred<Result<Long?>>()
            val viewModel = start({ answer.await() }, stored = INSTALLED + 1)
            viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Update)
            answer.complete(Result.success(INSTALLED))
            runCurrent()
            viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Home)
        }

    @Test
    fun anOfflineStartDoesNotWaitForTheReadTimeLimit() =
        runTest(dispatcher) {
            val viewModel = start(FakeMinVersionRemote.hanging(), stored = null)
            viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Home)
            currentTime shouldBe 0L
        }

    // trace: M2-46 HH-06.10
    @Test
    fun theStartIsReadyWhileTheSelfHealNeverAnswersAndItsNoticeComesOverTheHome() =
        runTest(dispatcher) {
            val online = CompletableDeferred<Unit>()
            val names = FakeHouseholdNameStore(HouseholdNameCopy("home", "Home"))
            val notices = SelfHealNotices(RemovedMember(online), names, backgroundScope)
            val viewModel = start(FakeMinVersionRemote.hanging(), stored = INSTALLED, notices)
            viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Home)
            currentTime shouldBe 0L
            online.complete(Unit)
            runCurrent()
            viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Notice(HouseholdNotice.Removed("Home")))
        }
}
