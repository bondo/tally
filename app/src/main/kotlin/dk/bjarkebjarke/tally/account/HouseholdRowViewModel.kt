package dk.bjarkebjarke.tally.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.household.HouseholdDetails
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/**
 * The name under Account's Household row (wireframe 18): that of the signed-in user's live household, else null. It
 * reads that one document, and only while the row is shown; nothing is kept once it is not, so the next account to
 * open the screen never sees the earlier name.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HouseholdRowViewModel
    @Inject
    constructor(
        me: CurrentMembership,
        details: HouseholdDetails,
    ) : ViewModel() {
        val name: StateFlow<String?> =
            me
                .current()
                .map { it?.householdId }
                .distinctUntilChanged()
                .flatMapLatest { id ->
                    if (id == null) {
                        flowOf(null)
                    } else {
                        // No name while the other household's is read.
                        details.household(id).map { (it as? HouseholdState.Live)?.name }.onStart { emit(null) }
                    }
                }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), null)
    }
