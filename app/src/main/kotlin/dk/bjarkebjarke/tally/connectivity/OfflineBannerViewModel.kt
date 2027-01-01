package dk.bjarkebjarke.tally.connectivity

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.domain.connectivity.BannerUpdates
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/**
 * Which bar the open-list screen shows (SYNC-01, OQ-14): none until the phone is known to be offline or to have a
 * change that has waited long (M2-411), then it stays while such a change is left. The Lists screen reads the same
 * [BannerUpdates].
 */
@HiltViewModel
class OfflineBannerViewModel
    @Inject
    constructor(
        banners: BannerUpdates,
    ) : ViewModel() {
        val banner: StateFlow<BannerState> =
            banners
                .updates()
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), BannerState.None)
    }

private const val STOP_TIMEOUT_MS = 5_000L
