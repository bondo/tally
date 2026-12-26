package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.ChangeLog
import dk.bjarkebjarke.tally.domain.list.ChangeLogs
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemValues
import dk.bjarkebjarke.tally.domain.list.LineWhat
import dk.bjarkebjarke.tally.domain.list.LogAnswer
import dk.bjarkebjarke.tally.domain.list.LogRow
import dk.bjarkebjarke.tally.domain.list.LogText
import dk.bjarkebjarke.tally.domain.list.OpenChangeLog
import dk.bjarkebjarke.tally.domain.list.Who
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.time.ZoneOffset

internal const val LIST = "l1"
internal const val PART = ChangeLog.PAGE / 4
private const val WAIT_MS = 10_000L

/** How the tests that tick and untick by turns tell of change [i]. */
internal fun ticked(i: Int) = if (i % 2 == 0) "Checked" else "Unchecked"

internal fun item(name: String) = ItemValues(ItemFields(name, null, null), false, null)

internal fun expect(
    met: Boolean,
    message: () -> String,
) {
    if (!met) throw AssertionError(message())
}

internal fun OpenChangeLog.answers(
    expected: LogAnswer,
    got: LogAnswer,
) = expect(got == expected) { "answered $got, not $expected" }

internal suspend fun ChangeLogWorld.opened(
    uid: String,
    logs: ChangeLogs = logs(uid),
): OpenChangeLog {
    val log = logs.open(LIST, ZoneOffset.UTC)
    log.answers(LogAnswer.Read, log.open())
    return log
}

internal suspend fun OpenChangeLog.text() = lines.first()

/** The rows but the days: who and what, newest first. */
internal suspend fun OpenChangeLog.shows(vararg expected: String) = showsAll(expected.toList())

internal suspend fun OpenChangeLog.showsAll(wanted: List<String>) {
    var last: List<String>? = null
    val met = withTimeoutOrNull(WAIT_MS) { lines.first { text -> told(text).also { last = it } == wanted } }
    expect(met != null) { "shows $last, not $wanted" }
}

private fun told(text: LogText?): List<String>? =
    text?.rows?.mapNotNull { row ->
        when (row) {
            is LogRow.Day -> {
                "not sent".takeIf { row.date == null }
            }

            is LogRow.OnlyYou -> {
                "only you"
            }

            is LogRow.Single -> {
                listOfNotNull(
                    name(row.who),
                    words(row.line.what),
                    row.line.mark?.name,
                    "unsent".takeIf { row.line.at == null },
                ).joinToString(" ")
            }

            is LogRow.Run -> {
                val more = if (row.complete) "" else " and more"
                "${name(row.who)} ${row.kind} ${row.lines.joinToString { words(it.what) }}$more"
            }
        }
    }

private fun name(who: Who) =
    when (who) {
        Who.Me -> "me"
        is Who.Member -> who.uid
        Who.Nobody -> "-"
    }

private fun words(what: LineWhat) =
    when (what) {
        is LineWhat.Added -> "Added ${what.item.fields.name}"
        is LineWhat.PutBack -> "PutBack ${what.item.fields.name}"
        is LineWhat.Removed -> "Removed ${what.name}"
        is LineWhat.Checked -> "${if (what.have) "Checked" else "Unchecked"} ${what.name}"
        is LineWhat.Renamed -> "Renamed ${what.from}>${what.to}"
        is LineWhat.Changed -> "Changed ${what.name}"
        is LineWhat.ListRenamed -> "ListRenamed ${what.from}>${what.to}"
    }
