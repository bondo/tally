package dk.bjarkebjarke.tally.join

import dk.bjarkebjarke.tally.domain.household.InviteLink
import dk.bjarkebjarke.tally.household.JoinProgress
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholds
import dk.bjarkebjarke.tally.testing.FakeSessionState
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

private const val CODE = "Kq3ZtW9xLm2RbV7nPc4D_Zx8Qw1Er5Ty3Ui7Op9As2D"

/** M1-20.3 (HH-03): what MainActivity does when the join screen closes, with fakes. */
@OptIn(ExperimentalCoroutinesApi::class)
class JoinCloseTest {
    private val households = FakeHouseholds(FakeCurrentMembership())
    private val viewModel = {
        JoinViewModel(FakeCurrentMembership(), households, FakeConnectivity(), JoinProgress(), FakeSessionState())
    }
    private val pending = PendingInvite()

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    @Test
    fun closingDropsTheCodeAndTheSameLinkOpenedAgainIsReadAgain() {
        val join = viewModel()
        pending.offer(InviteLink.of(CODE))
        join.open(CODE)
        closeInvite(join, pending)
        pending.code.value shouldBe null
        pending.offer(InviteLink.of(CODE))
        join.open(CODE)
        households.looked shouldBe listOf(CODE, CODE)
    }

    @Test
    fun aSignOutByTheSessionKeepsThePendingInvite() {
        val session = FakeSessionState(signedIn = true)
        val join = JoinViewModel(FakeCurrentMembership(), households, FakeConnectivity(), JoinProgress(), session)
        pending.offer(InviteLink.of(CODE))
        join.open(CODE)
        session.signedIn = false
        join.uiState.value shouldBe JoinUiState.Loading
        pending.code.value shouldBe CODE
    }
}
