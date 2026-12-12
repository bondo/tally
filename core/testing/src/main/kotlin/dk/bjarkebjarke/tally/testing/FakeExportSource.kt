package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.export.ExportRead
import dk.bjarkebjarke.tally.domain.export.ExportSource

/** An [ExportSource] that answers [answer] and counts its reads in [reads] (M2-28). */
class FakeExportSource(
    var answer: ExportRead = ExportRead.Lists(emptyList()),
) : ExportSource {
    var reads = 0
        private set

    override suspend fun read(): ExportRead {
        reads++
        return answer
    }
}
