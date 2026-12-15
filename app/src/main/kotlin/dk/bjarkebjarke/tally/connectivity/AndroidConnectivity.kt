package dk.bjarkebjarke.tally.connectivity

import android.content.Context
import android.net.ConnectivityManager
import android.net.ConnectivityManager.NetworkCallback
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET
import android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dk.bjarkebjarke.tally.domain.connectivity.Connectivity
import dk.bjarkebjarke.tally.domain.connectivity.ConnectivityUpdates
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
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

        override fun isOnline(): Boolean = manager.getNetworkCapabilities(manager.activeNetwork)?.reaches() == true

        /** The state now, then at every change of the default network or its validation (SYNC-01). */
        override fun updates(): Flow<Boolean> =
            callbackFlow {
                val callback =
                    object : NetworkCallback() {
                        override fun onCapabilitiesChanged(
                            network: Network,
                            capabilities: NetworkCapabilities,
                        ) {
                            trySend(capabilities.reaches())
                        }

                        override fun onLost(network: Network) {
                            trySend(false)
                        }
                    }
                trySend(isOnline())
                manager.registerDefaultNetworkCallback(callback)
                awaitClose { manager.unregisterNetworkCallback(callback) }
            }.distinctUntilChanged()
    }

private fun NetworkCapabilities.reaches(): Boolean =
    hasCapability(NET_CAPABILITY_INTERNET) && hasCapability(NET_CAPABILITY_VALIDATED)

@Module
@InstallIn(SingletonComponent::class)
interface ConnectivityModule {
    @Binds
    fun connectivity(implementation: AndroidConnectivity): Connectivity

    @Binds
    fun connectivityUpdates(implementation: AndroidConnectivity): ConnectivityUpdates
}
