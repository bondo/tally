package dk.bjarkebjarke.tally.start

import androidx.lifecycle.viewModelScope
import dk.bjarkebjarke.tally.account.idleDeleteAccount
import dk.bjarkebjarke.tally.testing.FakeAccountProfiles
import dk.bjarkebjarke.tally.testing.FakeEmailVerification
import dk.bjarkebjarke.tally.testing.FakeHouseholdNotices
import dk.bjarkebjarke.tally.testing.FakeLists
import dk.bjarkebjarke.tally.testing.FakeNameState
import dk.bjarkebjarke.tally.testing.FakeSessionState
import dk.bjarkebjarke.tally.testing.FakeUpdateGate
import dk.bjarkebjarke.tally.trace.RecordingSectionTracer
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

// trace: M2-153

/** M2-153 (#759): each gate of the real [StartViewModel] begins and ends its own section once per start. */
@OptIn(ExperimentalCoroutinesApi::class)
class StartSectionsTest {
    private val tracer = RecordingSectionTracer()
    private val update = FakeUpdateGate()
    private val session = FakeSessionState()
    private val email = FakeEmailVerification()
    private val name = FakeNameState()
    private val notices = FakeHouseholdNotices()
    private val applicationScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
    private var viewModel: StartViewModel? = null

    @Before
    fun main() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun end() {
        viewModel?.viewModelScope?.cancel()
        applicationScope.cancel()
        Dispatchers.resetMain()
    }

    private fun start() {
        val started =
            StartViewModel(
                update,
                session,
                LaterGates(email, name, notices, tracer, idleSignOut()),
                applicationScope,
                ResumeDeletion(idleDeleteAccount(), FakeAccountProfiles()),
                StartListDeletes(FakeLists("me"), noPrune(), noneLost(), applicationScope),
            )
        viewModel = started
        applicationScope.launch { started.uiState.collect() }
    }

    private fun once(vararg gates: String) = gates.flatMap { listOf("begin $it", "end $it") }

    @Test
    fun aSignedInStartTracesEveryGateOnce() {
        session.signedIn = true
        start()
        val gates = listOf("gate:update", "gate:emailVerified", "gate:name", "gate:selfHeal")
        // Per gate: begun, then ended, once; and nothing else was traced.
        gates.forEach { gate -> tracer.names.filter { it.endsWith(" $gate") } shouldBe once(gate) }
        tracer.names.size shouldBe 2 * gates.size
    }

    @Test
    fun aSignedOutStartTracesOnlyTheUpdateGate() {
        session.signedIn = false
        start()
        tracer.names shouldBe once("gate:update")
    }

    @Test
    fun anUnknownSessionLeavesTheLaterGatesUntraced() {
        start()
        tracer.names shouldBe once("gate:update")
    }
}
