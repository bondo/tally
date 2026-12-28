package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.session.SessionEnds
import dk.bjarkebjarke.tally.domain.session.SessionNote
import dk.bjarkebjarke.tally.domain.session.SessionNoteStore
import kotlinx.coroutines.flow.MutableStateFlow

/** The note of the session in memory (M2-374): what a process leaves here, the next one finds. */
class FakeSessionNoteStore(
    saved: SessionNote? = null,
) : SessionNoteStore {
    var writeFails = false
    val saved = MutableStateFlow(saved)

    override fun note() = saved

    override suspend fun update(change: (SessionNote?) -> SessionNote?): Boolean {
        if (!writeFails) saved.value = change(saved.value)
        return !writeFails
    }
}

/** The [SessionEnds] of a phone whose note is [saved], with no deletion and nothing unsent. */
fun sessionEnds(saved: SessionNote? = null) = SessionEnds(FakeSessionNoteStore(saved), { false }, { false })
