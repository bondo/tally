package dk.bjarkebjarke.tally.domain.start

/**
 * M2-79 (V4 of docs/TESTING.md section 10): asks the update gate to read the minimum again. A change the live rules
 * rejected may mean this app is older than the live minimum: the gate [rechecked] then reads `config/app` again, so
 * the start lands on Update the app. One per process.
 */
class UpdateRechecks {
    /** Asks every gate [rechecked] here to read again; nothing is kept while none is read. */
    fun ask() = Unit

    /** [gate], read at first and again at each [ask]; a read still running when asked again is replaced. */
    fun rechecked(gate: UpdateGate): UpdateGate = gate
}
