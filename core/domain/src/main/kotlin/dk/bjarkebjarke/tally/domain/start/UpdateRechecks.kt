package dk.bjarkebjarke.tally.domain.start

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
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

    /**
     * [gate], read at first and again at each [ask]; a read still running when asked again is replaced. Only a changed
     * answer is passed on: each read starts with the remembered one (M2-45).
     */
    fun rechecked(gate: UpdateGate): UpdateGate = Rechecked(gate)

    /** [gate] read again at each [ask]; kept as a field, so the app's graph test can reach the gate it wraps. */
    private inner class Rechecked(
        private val gate: UpdateGate,
    ) : UpdateGate {
        override suspend fun firstRead() = gate.firstRead()

        @OptIn(ExperimentalCoroutinesApi::class)
        override fun updateRequired(): Flow<Boolean> =
            asks.onStart { emit(Unit) }.flatMapLatest { gate.updateRequired() }.distinctUntilChanged()
    }
}
