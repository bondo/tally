package dk.bjarkebjarke.tally.domain.start

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.onStart

/**
 * M2-79 (V4 of docs/TESTING.md section 10): asks the update gate to read the minimum again. A change the live rules
 * rejected may mean this app is older than the live minimum: the gate [rechecked] then reads `config/app` again, so
 * the start lands on Update the app. One per process.
 */
class UpdateRechecks {
    private val asks = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Asks every gate [rechecked] here to read again; nothing is kept while none is read. */
    fun ask() {
        asks.tryEmit(Unit)
    }

    /** [gate], read at first and again at each [ask]; a read still running when asked again is replaced. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun rechecked(gate: UpdateGate): UpdateGate =
        UpdateGate { asks.onStart { emit(Unit) }.flatMapLatest { gate.updateRequired() } }
}
