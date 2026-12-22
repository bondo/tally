package dk.bjarkebjarke.tally.start

import dk.bjarkebjarke.tally.account.idleDeleteAccount
import dk.bjarkebjarke.tally.domain.household.HouseholdDoc
import dk.bjarkebjarke.tally.domain.household.HouseholdFacts
import dk.bjarkebjarke.tally.domain.household.HouseholdNameCopy
import dk.bjarkebjarke.tally.domain.household.HouseholdStart
import dk.bjarkebjarke.tally.domain.household.SelfHealNotices
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.openlist.SignedOutStart
import dk.bjarkebjarke.tally.testing.FakeAccountProfiles
import dk.bjarkebjarke.tally.testing.FakeEmailVerification
import dk.bjarkebjarke.tally.testing.FakeHouseholdNameStore
import dk.bjarkebjarke.tally.testing.FakeLists
import dk.bjarkebjarke.tally.testing.FakeNameState
import dk.bjarkebjarke.tally.testing.FakeSessionState
import dk.bjarkebjarke.tally.testing.FakeUpdateGate
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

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

// trace: M2-46 HH-06.10

/** M2-46 (#713): the real [StartViewModel] and [SelfHealNotices] on virtual time, signed in, every other gate open. */
@OptIn(ExperimentalCoroutinesApi::class)
class StartSelfHealTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setMain() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun resetMain() {
        Dispatchers.resetMain()
    }

    @Test
    fun theHomeIsReadyWhileTheSelfHealNeverAnswersAndTheNoticeComesOverIt() =
        runTest(dispatcher) {
            val online = CompletableDeferred<Unit>()
            val names = FakeHouseholdNameStore(HouseholdNameCopy("home", "Home"))
            val notices = SelfHealNotices(RemovedMember(online), names, backgroundScope)
            val viewModel =
                StartViewModel(
                    FakeUpdateGate(),
                    FakeSessionState().apply { signedIn = true },
                    LaterGates(FakeEmailVerification(), FakeNameState(), notices),
                    backgroundScope,
                    ResumeDeletion(idleDeleteAccount(), FakeAccountProfiles()),
                    StartListDeletes(FakeLists("me"), backgroundScope),
                )
            viewModel.uiState.launchIn(backgroundScope)
            runCurrent()
            viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Home)
            currentTime shouldBe 0L
            online.complete(Unit)
            runCurrent()
            viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Notice(HouseholdNotice.Removed("Home")))
        }
}
