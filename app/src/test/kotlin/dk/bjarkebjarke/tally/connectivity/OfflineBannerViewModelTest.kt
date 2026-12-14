package dk.bjarkebjarke.tally.connectivity

import dk.bjarkebjarke.tally.testing.FakeConnectivity
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

// trace: M2-35 SYNC-01.4

/** M2-35 (SYNC-01, OQ-14): the banner is on exactly while the phone is offline, and follows each change. */
@OptIn(ExperimentalCoroutinesApi::class)
class OfflineBannerViewModelTest {
    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    @Test
    fun noBannerBeforeAnythingIsKnownAndWhileOnline() =
        runTest {
            val model = OfflineBannerViewModel(FakeConnectivity(online = true))
            model.offline.value shouldBe false
            val seen = mutableListOf<Boolean>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.offline.collect { seen += it } }
            seen shouldBe listOf(false)
        }

    @Test
    fun theBannerShowsWhenOfflineAndGoesWhenOnlineAgain() =
        runTest {
            val connectivity = FakeConnectivity(online = false)
            val model = OfflineBannerViewModel(connectivity)
            val seen = mutableListOf<Boolean>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.offline.collect { seen += it } }
            connectivity.online = true
            connectivity.online = false
            // The state flow starts at "no banner" until the first report (offline here), then follows each change.
            seen shouldBe listOf(false, true, false, true)
        }
}
