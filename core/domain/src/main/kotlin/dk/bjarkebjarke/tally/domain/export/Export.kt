package dk.bjarkebjarke.tally.domain.export

import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.TallyList
import java.time.Instant

/** One visible list with all its items, as the export reads them (M2.md L17). */
data class ExportedList(
    val list: TallyList,
    val items: List<ListItem>,
)

/** Pure serializers for the in-app export (OQ-38, M2.md L17). Neither format carries a uid, an email or an id. */
object Export {
    fun toJson(
        exportedAt: Instant,
        lists: List<ExportedList>,
    ): String = "$exportedAt ${lists.size}" // stub: the tests fail until M2-27 is implemented

    fun toCsv(lists: List<ExportedList>): String = "${lists.size}" // stub
}
