package dk.bjarkebjarke.tally.domain.export

import dk.bjarkebjarke.tally.domain.connectivity.ConnectionResult
import dk.bjarkebjarke.tally.domain.connectivity.Connectivity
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
        error("not built yet: $format $connectivity ${source.read()} ${now()}")
}
