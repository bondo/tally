package dk.bjarkebjarke.tally.connectivity

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET
import android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetworkCapabilities

/** M1-30 (SYNC-03): online means the active network reaches the internet and Android has validated it. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AndroidConnectivityTest {
    private val app = RuntimeEnvironment.getApplication()
    private val manager = app.getSystemService(ConnectivityManager::class.java)
    private val connectivity = AndroidConnectivity(app)

    private fun activeNetworkWith(vararg capabilities: Int) {
        val network = manager.activeNetwork
        network shouldNotBe null
        val networkCapabilities: NetworkCapabilities = ShadowNetworkCapabilities.newInstance()
        capabilities.forEach { shadowOf(networkCapabilities).addCapability(it) }
        shadowOf(manager).setNetworkCapabilities(network, networkCapabilities)
    }

    @Test
    fun onlineWhenTheActiveNetworkReachesTheInternetAndIsValidated() {
        activeNetworkWith(NET_CAPABILITY_INTERNET, NET_CAPABILITY_VALIDATED)
        connectivity.isOnline() shouldBe true
    }

    @Test
    fun offlineWhenTheNetworkIsNotValidatedOrHasNoInternet() {
        activeNetworkWith(NET_CAPABILITY_INTERNET)
        connectivity.isOnline() shouldBe false
        activeNetworkWith(NET_CAPABILITY_VALIDATED)
        connectivity.isOnline() shouldBe false
    }

    @Test
    fun offlineWithoutAnActiveNetwork() {
        shadowOf(manager).setDefaultNetworkActive(false)
        shadowOf(manager).setActiveNetworkInfo(null)
        connectivity.isOnline() shouldBe false
    }

    @Test
    fun updatesStartWithTheCurrentStateAndFollowEachChangeOfTheDefaultNetwork() =
        runTest {
            activeNetworkWith(NET_CAPABILITY_INTERNET, NET_CAPABILITY_VALIDATED)
            val seen = mutableListOf<Boolean>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { connectivity.updates().toList(seen) }
            val callback = shadowOf(manager).networkCallbacks.single()
            val network = manager.activeNetwork!!
            val unvalidated = ShadowNetworkCapabilities.newInstance()
            shadowOf(unvalidated).addCapability(NET_CAPABILITY_INTERNET)
            val validated = ShadowNetworkCapabilities.newInstance()
            shadowOf(validated).addCapability(NET_CAPABILITY_INTERNET)
            shadowOf(validated).addCapability(NET_CAPABILITY_VALIDATED)
            callback.onCapabilitiesChanged(network, unvalidated)
            callback.onCapabilitiesChanged(network, unvalidated) // a repeat says nothing new
            callback.onCapabilitiesChanged(network, validated)
            callback.onLost(network)
            seen shouldBe listOf(true, false, true, false)
        }

    @Test
    fun theNetworkCallbackIsRemovedWhenTheCollectorStops() =
        runTest {
            val job = launch(UnconfinedTestDispatcher(testScheduler)) { connectivity.updates().collect { } }
            shadowOf(manager).networkCallbacks.size shouldBe 1
            job.cancel()
            shadowOf(manager).networkCallbacks.size shouldBe 0
        }
}
