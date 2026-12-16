package dk.bjarkebjarke.tally.connectivity

import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.domain.connectivity.WAITING_GRACE_MS
import dk.bjarkebjarke.tally.domain.list.UnsentChanges
import dk.bjarkebjarke.tally.domain.list.UnsentUpdates
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

// trace: M2-35.1 SYNC-01.4

/** M2-35, M2-35.1 (SYNC-01, OQ-14): the bar is on while offline or a change is unsent, and follows each. */
@OptIn(ExperimentalCoroutinesApi::class)
class OfflineBannerViewModelTest {
    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private val unsent = UnsentChanges()
    private val unsentUpdates = UnsentUpdates { unsent.updates }

    private fun model(connectivity: FakeConnectivity) =
        OfflineBannerViewModel(DeviceBannerUpdates(connectivity, unsentUpdates))

    @Test
    fun noBannerBeforeAnythingIsKnownAndWhileOnlineWithNothingUnsent() =
        runTest {
            val model = model(FakeConnectivity(online = true))
            model.banner.value shouldBe BannerState.None
            val seen = mutableListOf<BannerState>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.banner.collect { seen += it } }
            seen shouldBe listOf(BannerState.None)
        }

    @Test
    fun theBannerShowsWhenOfflineAndGoesWhenOnlineAgain() =
        runTest {
            val connectivity = FakeConnectivity(online = false)
            val model = model(connectivity)
            val seen = mutableListOf<BannerState>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.banner.collect { seen += it } }
            connectivity.online = true
            connectivity.online = false
            // The state flow starts at "no banner" until the first report (offline here), then follows each change.
            seen shouldBe listOf(BannerState.None, BannerState.Offline, BannerState.None, BannerState.Offline)
        }

    // M2-35.1: wireframe 06, the bar goes away when everything is sent, not when the network is back.
    @Test
    fun theBarStaysAfterTheNetworkReturnsWhileAWriteIsPendingAndGoesWhenItIsSent() =
        runTest {
            val connectivity = FakeConnectivity(online = false)
            val model = model(connectivity)
            val seen = mutableListOf<BannerState>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.banner.collect { seen += it } }
            unsent.report("overview", true)
            advanceTimeBy(WAITING_GRACE_MS + 1)
            connectivity.online = true
            unsent.report("overview", false)
            seen shouldBe listOf(BannerState.None, BannerState.Offline, BannerState.Waiting, BannerState.None)
        }

    // R1-02: online, each local write is pending until the server answers; no bar flashes for that.
    @Test
    fun noBarFlashesForAWriteSentWithinTheGrace() =
        runTest {
            val model = model(FakeConnectivity(online = true))
            val seen = mutableListOf<BannerState>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.banner.collect { seen += it } }
            unsent.report("items", true)
            advanceTimeBy(WAITING_GRACE_MS - 1)
            unsent.report("items", false)
            advanceTimeBy(WAITING_GRACE_MS * 2)
            seen shouldBe listOf(BannerState.None)
        }

    @Test
    fun waitingShowsOnlineWhenAWriteStaysPendingBeyondTheGrace() =
        runTest {
            val model = model(FakeConnectivity(online = true))
            val seen = mutableListOf<BannerState>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.banner.collect { seen += it } }
            unsent.report("items", true)
            advanceTimeBy(WAITING_GRACE_MS + 1)
            unsent.report("items", false)
            seen shouldBe listOf(BannerState.None, BannerState.Waiting, BannerState.None)
        }
}
