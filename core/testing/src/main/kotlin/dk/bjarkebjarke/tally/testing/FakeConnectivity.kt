package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.connectivity.Connectivity
import dk.bjarkebjarke.tally.domain.connectivity.ConnectivityUpdates
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** A [Connectivity] that answers what the test set last (SYNC-03); online unless told otherwise. */
class FakeConnectivity(
    online: Boolean = true,
) : Connectivity,
    ConnectivityUpdates {
    private val state = MutableStateFlow(online)

    var online: Boolean
        get() = state.value
        set(value) {
            state.value = value
        }

    override fun isOnline(): Boolean = online

    override fun updates(): Flow<Boolean> = state
}
