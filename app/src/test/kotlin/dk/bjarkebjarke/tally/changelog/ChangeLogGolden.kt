package dk.bjarkebjarke.tally.changelog

import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemValues
import dk.bjarkebjarke.tally.domain.list.LineWhat
import dk.bjarkebjarke.tally.domain.list.LogEnd
import dk.bjarkebjarke.tally.domain.list.LogLine
import dk.bjarkebjarke.tally.domain.list.LogRow
import dk.bjarkebjarke.tally.domain.list.LogText
import dk.bjarkebjarke.tally.domain.list.RunKind
import dk.bjarkebjarke.tally.domain.list.StepMark
import dk.bjarkebjarke.tally.domain.list.Who
import dk.bjarkebjarke.tally.domain.list.YearChange
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** One wireframe of the log of changes: what the screen shows, how high it is drawn and the run it unfolds. */
data class ChangeLogGolden(
    val state: ChangeLogUiState,
    val list: String = "Indk\u00F8b",
    val height: Int = 640,
    val heightAt200: Int = height,
    val tap: String? = null,
)

internal val ZONE: ZoneId = ZoneId.of("Europe/Copenhagen")
internal val TODAY: LocalDate = LocalDate.of(2026, 12, 12)
internal val NAMES = mapOf("anna" to "Anna", "mikkel" to "Mikkel")

private val anna = Who.Member("anna")
private val mikkel = Who.Member("mikkel")

private val yesterday = TODAY.minusDays(1)
private val day10 = LocalDate.of(2026, 12, 10)
private val day2 = LocalDate.of(2026, 12, 2)
private val day28 = LocalDate.of(2026, 11, 28)
private val day20 = LocalDate.of(2026, 11, 20)
private val shared = LocalDate.of(2026, 12, 1)

private var ids = 0

private fun instant(
    day: LocalDate,
    time: String,
) = day.atTime(LocalTime.parse(time)).atZone(ZONE).toInstant()

/** One line; [time] null: not sent yet. */
private fun line(
    what: LineWhat,
    day: LocalDate,
    time: String?,
    mark: StepMark? = null,
) = LogLine("log", "${ids++}", time?.let { instant(day, it) }, mark, what)

private fun single(
    who: Who,
    what: LineWhat,
    day: LocalDate,
    time: String?,
    mark: StepMark? = null,
) = LogRow.Single(who, line(what, day, time, mark))

private fun ticked(name: String) = LineWhat.Checked(name, have = true)

private fun unticked(name: String) = LineWhat.Checked(name, have = false)

private fun added(
    name: String,
    year: Int? = null,
    reRelease: Int? = null,
    have: Boolean = false,
) = LineWhat.Added(ItemValues(ItemFields(name, year, reRelease), have, createdAt = null))

private fun putBack(name: String) = LineWhat.PutBack(ItemValues(ItemFields(name, null, null), false, null))

private fun renamed(
    from: String,
    to: String,
    reRelease: YearChange? = null,
) = LineWhat.Renamed(from, to, null, reRelease)

/** A run of [count] ticks, newest first, over [times] (first to last); [names] are the first ones. */
private fun ticks(
    who: Who,
    count: Int,
    day: LocalDate,
    times: Pair<String, String>,
    names: List<String>,
): LogRow.Run {
    val all = names + List(count - names.size) { "Vare $it" }
    val lines = all.mapIndexed { i, name -> line(ticked(name), day, if (i == count - 1) times.first else times.second) }
    return LogRow.Run(who, RunKind.Ticked, lines, complete = true)
}

private fun adds(
    day: LocalDate,
    vararg items: Pair<String, LineWhat.Added>,
) = LogRow.Run(Who.Me, RunKind.Added, items.map { (time, what) -> line(what, day, time) }, complete = true)

private fun shown(
    end: LogEnd,
    vararg rows: LogRow,
) = ChangeLogUiState.Shown(LogText(rows.toList(), end))

private val more = LogEnd.More(null)

private val everyKind =
    shown(
        more,
        LogRow.Day(TODAY),
        single(Who.Me, ticked("Kaffe"), TODAY, "09:31"),
        ticks(anna, 5, TODAY, "08:40" to "08:52", listOf("Ost", "Br\u00F8d", "Bananer")),
        single(Who.Me, putBack("Sm\u00F8r"), TODAY, "08:12", StepMark.Undo),
        single(Who.Me, LineWhat.Removed("Sm\u00F8r"), TODAY, "08:11"),
        LogRow.Day(yesterday),
        single(mikkel, renamed("M\u00E6lk", "Havrem\u00E6lk"), yesterday, "19:20"),
        single(mikkel, ticked("Rugbr\u00F8d"), yesterday, "16:31", StepMark.Redo),
        single(mikkel, unticked("Rugbr\u00F8d"), yesterday, "16:30", StepMark.Undo),
        single(mikkel, ticked("Rugbr\u00F8d"), yesterday, "16:29"),
        LogRow.Day(day10),
        single(anna, LineWhat.ListRenamed("Mad", "Indk\u00F8b"), day10, "17:02"),
        single(anna, LineWhat.Changed("\u00C6g", null, null), day10, "17:01"),
        single(anna, added("\u00C6g"), day10, "17:00"),
    )

private val manyInARow =
    shown(
        more,
        LogRow.Day(TODAY),
        ticks(anna, 12, TODAY, "08:40" to "08:52", listOf("Ost", "Br\u00F8d", "Bananer")),
        adds(
            TODAY,
            "07:58" to added("\u00C6g"),
            "07:57" to added("Sm\u00F8r"),
            "07:57" to added("Havregryn"),
            "07:55" to added("Kaffe"),
        ),
        LogRow.Day(yesterday),
        single(Who.Me, ticked("Rugbr\u00F8d"), yesterday, "18:15"),
        single(Who.Me, ticked("M\u00E6lk"), yesterday, "18:14"),
        single(mikkel, LineWhat.Removed("Juice"), yesterday, "17:40"),
        ticks(mikkel, 4, yesterday, "17:20" to "17:31", listOf("Pasta", "Ris", "L\u00F8g")).copy(complete = false),
    )

private val sinceShare =
    shown(
        LogEnd.SinceShare(shared),
        LogRow.Day(yesterday),
        single(Who.Me, ticked("Dove"), yesterday, "20:14"),
        single(anna, added("Dove", 1991), yesterday, "20:02"),
        LogRow.Day(day2),
        single(anna, unticked("Heart"), day2, "18:45"),
        single(anna, ticked("Star"), day2, "18:44"),
    )

private val sinceFirstRecord =
    shown(
        LogEnd.SinceStart(day20),
        LogRow.Day(yesterday),
        single(Who.Me, ticked("Skaters 1974"), yesterday, "20:14"),
        single(Who.Me, unticked("Sleigh ride 1973"), yesterday, "20:13"),
        LogRow.Day(day20),
        single(Who.Me, LineWhat.Removed("Snowman 1969"), day20, "19:32"),
        single(Who.Me, added("Skaters 1974"), day20, "19:30"),
    )

private val onlyCreator =
    shown(
        LogEnd.SinceStart(day20),
        LogRow.Day(day2),
        single(anna, ticked("M\u00E6lk"), day2, "18:44"),
        single(Who.Me, added("M\u00E6lk"), day2, "17:10"),
        LogRow.OnlyYou(shared),
        LogRow.Day(day28),
        single(Who.Me, LineWhat.Removed("Juice"), day28, "19:32"),
        ticks(Who.Nobody, 4, day28, "16:20" to "16:28", listOf("Ost", "Br\u00F8d", "Kaffe")),
        LogRow.Day(day20),
        single(Who.Nobody, added("Juice"), day20, "12:06"),
        single(Who.Me, added("Ost"), day20, "12:01"),
    )

private val someoneLeft =
    shown(
        more,
        LogRow.Day(TODAY),
        single(anna, ticked("Kaffe"), TODAY, "09:12"),
        LogRow.Day(yesterday),
        single(Who.Nobody, renamed("M\u00E6lk", "Havrem\u00E6lk"), yesterday, "19:20"),
        single(Who.Me, ticked("Rugbr\u00F8d"), yesterday, "18:15"),
        ticks(Who.Nobody, 12, yesterday, "17:20" to "17:41", listOf("Pasta", "Ris", "L\u00F8g")),
        single(Who.Nobody, LineWhat.Removed("Juice"), yesterday, "17:02"),
        single(anna, added("Pasta"), yesterday, "16:48"),
    )

private val sharingStopped =
    shown(
        more,
        LogRow.Day(TODAY),
        single(Who.Me, added("Kaffe"), TODAY, "09:12"),
        LogRow.Day(yesterday),
        single(Who.Nobody, putBack("Juice"), yesterday, "19:21", StepMark.Undo),
        single(Who.Nobody, LineWhat.Removed("Juice"), yesterday, "19:20"),
        single(Who.Nobody, unticked("Rugbr\u00F8d"), yesterday, "18:15"),
        single(Who.Me, ticked("Rugbr\u00F8d"), yesterday, "18:02"),
        single(Who.Nobody, LineWhat.ListRenamed("Mad", "Indk\u00F8b"), yesterday, "17:02"),
    )

private val nothingOlder =
    shown(
        LogEnd.More(instant(LocalDate.of(2026, 12, 3), "14:05")),
        LogRow.Day(yesterday),
        single(Who.Me, ticked("Rugbr\u00F8d"), yesterday, "18:15"),
        single(anna, ticked("Kaffe"), yesterday, "17:58"),
        LogRow.Day(day10),
        single(mikkel, LineWhat.Removed("Juice"), day10, "17:40"),
    ).copy(addedNothing = true)

private val offline =
    shown(
        more,
        LogRow.Day(null),
        single(Who.Me, ticked("Sm\u00F8r"), TODAY, null),
        single(Who.Me, added("Sm\u00F8r"), TODAY, null),
        LogRow.Day(TODAY),
        single(anna, ticked("Kaffe"), TODAY, "08:12"),
        LogRow.Day(yesterday),
        single(mikkel, renamed("M\u00E6lk", "Havrem\u00E6lk"), yesterday, "19:20"),
        single(Who.Me, ticked("Rugbr\u00F8d"), yesterday, "18:15"),
    ).copy(offline = true, problem = OlderProblem.NeedsConnection)

private val years =
    shown(
        more,
        LogRow.Day(yesterday),
        single(anna, LineWhat.Changed("Heart", YearChange(1968, 1986), null), yesterday, "19:20"),
        single(Who.Me, renamed("Dove", "White dove", YearChange(null, 2021)), yesterday, "18:02"),
        single(mikkel, LineWhat.Changed("Sleigh", YearChange(1991, null), null), yesterday, "17:44"),
        adds(
            yesterday,
            "17:40" to added("Candle", 1992),
            "17:39" to added("Star", 1985, 2015),
            "17:38" to added("Bell", 1984, have = true),
        ),
        single(anna, added("Angel with trumpet and two small stars, gold-plated", 1989), yesterday, "17:31"),
    )

internal val CHANGE_LOG_GOLDENS: Map<String, ChangeLogGolden> =
    mapOf(
        "EveryKind" to ChangeLogGolden(everyKind, height = 1100, heightAt200 = 2540),
        "ManyInARow" to ChangeLogGolden(manyInARow, height = 900, heightAt200 = 1900, tap = "Havregryn"),
        "SinceShare" to ChangeLogGolden(sinceShare, "Christmas mobiles", heightAt200 = 1400),
        "SinceFirstRecord" to ChangeLogGolden(sinceFirstRecord, "Christmas plates 1970\u20131999", heightAt200 = 1400),
        "OnlyCreator" to ChangeLogGolden(onlyCreator, height = 900, heightAt200 = 1900),
        "SomeoneLeft" to ChangeLogGolden(someoneLeft, heightAt200 = 1500),
        "SharingStopped" to ChangeLogGolden(sharingStopped, heightAt200 = 1500),
        "NothingOlder" to ChangeLogGolden(nothingOlder, heightAt200 = 1500),
        "Offline" to ChangeLogGolden(offline),
        "OfflineNone" to ChangeLogGolden(ChangeLogUiState.NotOnPhone),
        "Empty" to ChangeLogGolden(shown(LogEnd.SinceStart(null))),
        "Years" to ChangeLogGolden(years, "Christmas mobiles", height = 900, heightAt200 = 2100, tap = "Candle"),
        "Failed" to ChangeLogGolden(ChangeLogUiState.Failed(offline = false, retrying = false)),
    )
