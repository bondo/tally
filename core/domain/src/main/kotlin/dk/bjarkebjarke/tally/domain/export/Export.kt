package dk.bjarkebjarke.tally.domain.export

import dk.bjarkebjarke.tally.domain.list.HandOrder
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.TallyList
import java.time.Instant

/**
 * One visible list with all its items, as the export reads them (M2.md L17), and with its My order when it is in that
 * (M2.md K18); [unconfirmed]: as [dk.bjarkebjarke.tally.domain.list.OpenList.Open.unconfirmed].
 */
data class ExportedList(
    val list: TallyList,
    val items: List<ListItem>,
    val order: HandOrder? = null,
    val unconfirmed: Set<String> = emptySet(),
)

/**
 * Pure serializers for the in-app export (OQ-38, M2.md L17). Key and column names are a fixed English file format.
 * Neither format carries a uid, an email or an id.
 */
object Export {
    private const val HEX_RADIX = 16
    private const val UNICODE_ESCAPE_DIGITS = 4
    private const val CSV_SPECIAL = ",\"\n\r"
    private val formulaCellStart = Regex("(?<=^|[;\\r\\n])(?=\"*[=+\\-@\\t\\r])")

    /** The UTF-8 byte order mark: without it Excel reads the file in the system's code page and garbles æ, ø, å. */
    private const val UTF8_BOM = "\uFEFF"
    private const val CSV_HEADER = "list,type,item,have,releaseYear,reReleaseYear"

    fun toJson(
        exportedAt: Instant,
        lists: List<ExportedList>,
    ): String =
        buildString {
            append("{\"format\":\"tally-export\",\"version\":1,\"exportedAt\":")
            appendJsonString(exportedAt.toString())
            append(",\"lists\":[")
            lists.forEachIndexed { index, exported ->
                if (index > 0) append(',')
                appendList(exported)
            }
            append("]}")
        }

    fun toCsv(lists: List<ExportedList>): String =
        buildString {
            append(UTF8_BOM).append(CSV_HEADER).append("\r\n")
            for (exported in lists) appendRows(exported)
        }

    /** One row per item; a list without items has one row with the item's columns empty, as the JSON keeps it too. */
    private fun StringBuilder.appendRows(exported: ExportedList) {
        val listCells = "${csvField(exported.list.name)},${kindName(exported.list)},"
        if (exported.items.isEmpty()) append(listCells).append(",,,\r\n")
        for (item in exported.items) {
            append(listCells)
            append(csvField(item.name)).append(',')
            append(item.have).append(',')
            append(item.releaseYear?.toString().orEmpty()).append(',')
            append(item.reReleaseYear?.toString().orEmpty()).append("\r\n")
        }
    }

    private fun kindName(list: TallyList): String = list.kind.name.lowercase()

    private fun StringBuilder.appendList(exported: ExportedList) {
        append("{\"name\":")
        appendJsonString(exported.list.name)
        append(",\"kind\":\"").append(kindName(exported.list)).append("\",\"shared\":")
        append(exported.list.sharedWith != null)
        append(",\"items\":[")
        exported.items.forEachIndexed { index, item ->
            if (index > 0) append(',')
            append("{\"name\":")
            appendJsonString(item.name)
            append(",\"have\":").append(item.have)
            append(",\"releaseYear\":").append(item.releaseYear)
            append(",\"reReleaseYear\":").append(item.reReleaseYear)
            append('}')
        }
        append("]}")
    }

    /** RFC 8259 string: quotes, backslashes, control characters escaped; all else, non-BMP included, as is. */
    private fun StringBuilder.appendJsonString(text: String) {
        append('"')
        for (c in text) {
            when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c == '\n' -> append("\\n")
                c == '\r' -> append("\\r")
                c == '\t' -> append("\\t")
                c < ' ' -> append("\\u").append(c.code.toString(HEX_RADIX).padStart(UNICODE_ESCAPE_DIGITS, '0'))
                else -> append(c)
            }
        }
        append('"')
    }

    /**
     * RFC 4180: a field with a comma, a quote or a line break is quoted, quotes doubled. A formula character (also
     * behind a run of quotes) at the start of a name, or after a ';', CR or LF inside it, gets a leading quote so a
     * spreadsheet shows text however it splits cells (Danish Excel uses ';'; OWASP, CWE-1236). Another member of a
     * shared list writes these names.
     */
    private fun csvField(text: String): String {
        val safe = text.replace(formulaCellStart, "'")
        return if (safe.any { it in CSV_SPECIAL }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
    }
}
