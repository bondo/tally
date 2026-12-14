package dk.bjarkebjarke.tally.connectivity

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.connectivity.ConnectivityUpdates
import dk.bjarkebjarke.tally.domain.connectivity.offlineBanner
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/** Whether the offline banner shows (SYNC-01, OQ-14): off until the phone is known to be offline. */
@HiltViewModel
class OfflineBannerViewModel
    @Inject
    constructor(
        connectivity: ConnectivityUpdates,
    ) : ViewModel() {
        val offline: StateFlow<Boolean> =
            offlineBanner(connectivity.updates())
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), false)
    }

private const val STOP_TIMEOUT_MS = 5_000L
