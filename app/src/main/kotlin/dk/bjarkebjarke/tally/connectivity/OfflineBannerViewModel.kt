package dk.bjarkebjarke.tally.connectivity

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.domain.connectivity.BannerUpdates
import dk.bjarkebjarke.tally.domain.list.UnsentUpdates
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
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
        unsent: UnsentUpdates,
    ) : ViewModel() {
        /** Here, so that a change of screen or of the activity does not say the same wait again. */
        val waitAnnouncement = WaitAnnouncement()

        init {
            // Not from [banner]: offline hides whether the wait goes on
            viewModelScope.launch {
                unsent.overdue.collect { if (it) waitAnnouncement.waitBegan() else waitAnnouncement.waitEnded() }
            }
        }

        val banner: StateFlow<BannerState> =
            banners
                .updates()
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), BannerState.None)
    }

private const val STOP_TIMEOUT_MS = 5_000L
