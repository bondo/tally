package dk.bjarkebjarke.tally.domain.export

import dk.bjarkebjarke.tally.domain.connectivity.ConnectionResult
import dk.bjarkebjarke.tally.domain.connectivity.Connectivity
import dk.bjarkebjarke.tally.domain.connectivity.whenOnline
import dk.bjarkebjarke.tally.domain.list.sortItems
import java.time.Instant

/** The two export formats of the file picker's choice (M2.md L17). */
enum class ExportFormat { Json, Csv }

/** A finished export: the name offered to the file picker, its MIME type and the text to write. */
data class ExportFile(
    val name: String,
    val mimeType: String,
    val content: String,
)

/** What a server read of every visible list and its items answered. */
sealed interface ExportRead {
    data class Lists(
        val lists: List<ExportedList>,
    ) : ExportRead

    data object Failed : ExportRead
}

/** Reads every visible list and its items from the server, once (M2.md L17). Throws nothing but cancellation. */
interface ExportSource {
    suspend fun read(): ExportRead
}

sealed interface ExportOutcome {
    data class Ready(
        val file: ExportFile,
    ) : ExportOutcome

    data object Failed : ExportOutcome
}

/** Builds the export file: needs a connection (SYNC-03), reads once per call, never writes anything itself. */
class DataExport(
    private val connectivity: Connectivity,
    private val source: ExportSource,
    private val now: () -> Instant,
) {
    suspend fun prepare(format: ExportFormat): ConnectionResult<ExportOutcome> =
        connectivity.whenOnline {
            when (val read = source.read()) {
                is ExportRead.Failed -> ExportOutcome.Failed
                is ExportRead.Lists -> ExportOutcome.Ready(file(format, inAppOrder(read.lists)))
            }
        }

    /** The server answers by document id; each list's items are written as the app shows them (ITEM-05, ITEM-08). */
    private fun inAppOrder(lists: List<ExportedList>): List<ExportedList> =
        lists.map { it.copy(items = it.order?.sort(it.items, it.unconfirmed) ?: sortItems(it.list.kind, it.items)) }

    private fun file(
        format: ExportFormat,
        lists: List<ExportedList>,
    ): ExportFile =
        when (format) {
            ExportFormat.Json -> ExportFile("tally-export.json", "application/json", Export.toJson(now(), lists))
            ExportFormat.Csv -> ExportFile("tally-export.csv", "text/csv", Export.toCsv(lists))
        }
}
