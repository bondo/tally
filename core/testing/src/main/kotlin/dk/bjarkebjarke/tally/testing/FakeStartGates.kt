package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.start.EmailVerification
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import dk.bjarkebjarke.tally.domain.start.HouseholdNotices
import dk.bjarkebjarke.tally.domain.start.NameState
import dk.bjarkebjarke.tally.domain.start.UpdateGate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf

/** An [UpdateGate] the test drives (START-01); no update required until the test says so. */
class FakeUpdateGate : UpdateGate {
    private val state = MutableStateFlow(false)

    var required: Boolean
        get() = state.value
        set(value) {
            state.value = value
        }

    override fun updateRequired(): Flow<Boolean> = state
}

/** An [EmailVerification] the test drives (AUTH-06); verified until the test says otherwise. */
class FakeEmailVerification : EmailVerification {
    private val state = MutableStateFlow(true)

    var isVerified: Boolean
        get() = state.value
        set(value) {
            state.value = value
        }

    override fun verified(): Flow<Boolean> = state
}

/** A [NameState] the test drives (AUTH-12); a name is saved until the test says otherwise. */
class FakeNameState : NameState {
    private val state = MutableStateFlow(true)

    var isSaved: Boolean
        get() = state.value
        set(value) {
            state.value = value
        }

    override fun saved(): Flow<Boolean> = state
}

/** A [HouseholdNotices] the test drives (HH-06): no notice until the test sets one, [next] once it is acknowledged. */
class FakeHouseholdNotices : HouseholdNotices {
    private val state = MutableStateFlow<HouseholdNotice?>(null)

    var notice: HouseholdNotice?
        get() = state.value
        set(value) {
            state.value = value
        }

    val rechecks = mutableListOf<Boolean>()

    var check: CompletableDeferred<Unit>? = null // while set, a check runs until the test completes it
    var checksEnded = 0
        private set

    /** The notice an OK's new check raises (M2-156), if any. */
    var next: HouseholdNotice? = null

    override fun pending(): Flow<HouseholdNotice?> = state

    var heldQuiet = false // while set, [held] tells what is pending and no later change
    override val held: Flow<HouseholdNotice?>
        get() = if (heldQuiet) flowOf(state.value) else state

    override suspend fun acknowledge(notice: HouseholdNotice) {
        if (state.value == notice) state.value = next.also { next = null }
    }

    override suspend fun recheck(householdRefused: Boolean) {
        rechecks += householdRefused
        check?.await()
        checksEnded++
    }
}
