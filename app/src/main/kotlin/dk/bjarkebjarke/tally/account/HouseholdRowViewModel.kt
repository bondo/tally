package dk.bjarkebjarke.tally.account

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.household.HouseholdDetails
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject

/** Stub (M2-181): no name yet. */
@HiltViewModel
class HouseholdRowViewModel
    @Inject
    constructor(
        val me: CurrentMembership,
        val details: HouseholdDetails,
    ) : ViewModel() {
        val name: StateFlow<String?> = MutableStateFlow<String?>(null).asStateFlow()
    }
