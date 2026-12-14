package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.connectivity.Connectivity
import dk.bjarkebjarke.tally.domain.connectivity.ConnectivityUpdates
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** A [Connectivity] that answers what the test set last (SYNC-03); online unless told otherwise. */
class FakeConnectivity(
    var online: Boolean = true,
) : Connectivity,
    ConnectivityUpdates {
    override fun isOnline(): Boolean = online

    override fun updates(): Flow<Boolean> = emptyFlow()
}
