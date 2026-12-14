package dk.bjarkebjarke.tally.connectivity

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET
import android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dk.bjarkebjarke.tally.domain.connectivity.Connectivity
import dk.bjarkebjarke.tally.domain.connectivity.ConnectivityUpdates
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import javax.inject.Inject

/**
 * Online when the active network reaches the internet and Android has validated it. Unvalidated networks (a captive
 * portal, the seconds before Wi-Fi validation ends) count as offline: a server call there would hang, not fail.
 */
class AndroidConnectivity
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : Connectivity,
        ConnectivityUpdates {
        private val manager = context.getSystemService(ConnectivityManager::class.java)

        override fun isOnline(): Boolean {
            val capabilities = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
            return capabilities.hasCapability(NET_CAPABILITY_INTERNET) &&
                capabilities.hasCapability(NET_CAPABILITY_VALIDATED)
        }

        // Stub for the failing-test commit (M2-35): the real one follows.
        override fun updates(): Flow<Boolean> = emptyFlow()
    }

@Module
@InstallIn(SingletonComponent::class)
interface ConnectivityModule {
    @Binds
    fun connectivity(implementation: AndroidConnectivity): Connectivity
}
