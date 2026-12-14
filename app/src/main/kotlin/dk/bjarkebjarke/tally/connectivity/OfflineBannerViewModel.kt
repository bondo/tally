package dk.bjarkebjarke.tally.connectivity

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.connectivity.ConnectivityUpdates
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/** Stub for the failing-test commit (M2-35): the real one follows. */
@HiltViewModel
class OfflineBannerViewModel
    @Inject
    constructor(
        connectivity: ConnectivityUpdates,
    ) : ViewModel() {
        val offline: StateFlow<Boolean> =
            connectivity.updates().map { false }.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    }
