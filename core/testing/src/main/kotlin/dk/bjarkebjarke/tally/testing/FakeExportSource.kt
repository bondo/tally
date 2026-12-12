package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.export.ExportRead
import dk.bjarkebjarke.tally.domain.export.ExportSource
import kotlinx.coroutines.CompletableDeferred

/** An [ExportSource] that answers [answer] and counts its reads in [reads]; with a [gate] set, a read waits for it. */
class FakeExportSource(
    var answer: ExportRead = ExportRead.Lists(emptyList()),
) : ExportSource {
    var gate: CompletableDeferred<Unit>? = null

    var reads = 0
        private set

    override suspend fun read(): ExportRead {
        reads++
        gate?.await()
        return answer
    }
}
