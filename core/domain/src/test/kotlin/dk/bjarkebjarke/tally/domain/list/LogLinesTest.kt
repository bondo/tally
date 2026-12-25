package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random

// trace: M3-24.3 LIST-08.1 LIST-08.2 LIST-08.4 LIST-08.5 LIST-08.6 LIST-08.7 LIST-08.8 LIST-08.10

private val ZONE = ZoneId.of("Europe/Copenhagen")

private fun t(iso: String) = Instant.parse(iso)

private val NOON = t("2026-12-10T12:00:00Z")
private val TODAY = LocalDate.of(2026, 12, 10)

private val MILK = ItemValues(ItemFields("Milk", 1989, 2015), have = true, createdAt = null)

private val TICK = LoggedWhat.Check(true)

private fun change(
    n: Int,
    at: Instant? = NOON.minusSeconds(n * 60L),
    what: LoggedWhat = TICK,
    who: Who = Who.Me,
    mark: StepMark? = null,
) = LoggedChange(who, "a", LogEntry("$n", at, what, "Milk", mark))

private fun LoggedChange.unnamedItem() = copy(entry = entry.copy(itemName = null))

private val ME = LogViewer("me", "me", null, emptyMap())

private fun read(
    changes: List<LoggedChange>,
    older: Boolean = false,
    viewer: LogViewer = ME,
    historyPrivate: Boolean = false,
    firstRecord: Instant? = null,
) = LogLines.of(ChangeLogPage(changes, null, older, null), viewer, historyPrivate, firstRecord, ZONE)

/** The rows as short words: a day, the divider, a single change by its number, or a run with its numbers. */
private fun LogText.shape() =
    rows.map { row ->
        when (row) {
            is LogRow.Day -> "day ${row.date}"
            is LogRow.OnlyYou -> "only you ${row.sharedOn}"
            is LogRow.Single -> row.line.entryId
            is LogRow.Run -> row.lines.joinToString("+") { it.entryId } + if (row.complete) "" else "+?"
        }
    }

private fun LogText.lines() =
    rows.flatMap {
        when (it) {
            is LogRow.Single -> listOf(it.line)
            is LogRow.Run -> it.lines
            else -> emptyList()
        }
    }

/** What makes two neighbouring changes one kind of one person on one day; null for one that is never in a run. */
private fun together(
    c: LoggedChange,
    historyFrom: Instant?,
): Any? {
    val what = c.entry.what
    val kind =
        when {
            c.entry.mark != null -> null
            what is LoggedWhat.Check -> "check ${what.have}"
            what is LoggedWhat.Add -> "add"
            what is LoggedWhat.Removal -> "removal"
            else -> null
        } ?: return null
    val at = c.entry.at
    val old = historyFrom != null && at != null && at < historyFrom
    return listOf(c.who, kind, at?.atZone(ZONE)?.toLocalDate(), old)
}

/** Random changes, newest first, with few kinds and people so that runs are common. */
private fun world(rnd: Random): List<LoggedChange> {
    val whats = listOf(TICK, TICK, LoggedWhat.Check(false), LoggedWhat.Add(MILK), LoggedWhat.Unknown)
    var at = NOON
    return List(rnd.nextInt(40)) { n ->
        at = at.minusSeconds(if (rnd.nextInt(8) == 0) 40_000 else 60)
        change(
            n,
            if (n < 3 && rnd.nextInt(4) == 0) null else at,
            whats.random(rnd),
            if (rnd.nextInt(6) == 0) Who.Nobody else Who.Me,
            if (rnd.nextInt(10) == 0) StepMark.Undo else null,
        )
    }.sortedByDescending { it.entry.at ?: Instant.MAX }
}

class LogLinesTest :
    FunSpec({
        test("every kind of change gives its line, with names, years, check and mark") {
            val before = ItemFields("Mlik", 1968, null)
            val after = ItemFields("Milk", null, 2016)
            val cases =
                listOf(
                    LoggedWhat.Add(MILK) to LineWhat.Added(MILK),
                    LoggedWhat.Removal(MILK) to LineWhat.Removed("Milk"),
                    TICK to LineWhat.Checked("Milk", true),
                    LoggedWhat.Check(false) to LineWhat.Checked("Milk", false),
                    LoggedWhat.Edit(before, after) to
                        LineWhat.Renamed("Mlik", "Milk", YearChange(1968, null), YearChange(null, 2016)),
                    LoggedWhat.Edit(ItemFields("x", 1968), ItemFields("x", 1986)) to
                        LineWhat.Changed("Milk", YearChange(1968, 1986), null),
                    LoggedWhat.ListRenamed("Food", "Shop") to LineWhat.ListRenamed("Food", "Shop"),
                    LoggedWhat.Unknown to LineWhat.Changed("Milk", null, null),
                )
            cases.forEach { (what, line) ->
                read(listOf(change(1, what = what))).lines().single().what shouldBe line
            }
            val put = change(2, what = LoggedWhat.Add(MILK), mark = StepMark.Redo)
            read(listOf(put)).lines().single() shouldBe
                LogLine("a", "2", put.entry.at, StepMark.Redo, LineWhat.PutBack(MILK))
            val nameless = change(3, what = LoggedWhat.Unknown).unnamedItem()
            read(listOf(nameless)).lines().single().what shouldBe LineWhat.Changed(null, null, null)
            val tick = change(4).unnamedItem()
            read(listOf(tick)).lines().single().what shouldBe LineWhat.Changed(null, null, null)
        }

        test("a move is never a line") {
            val log = ReadLog("a", "me", listOf(change(1, what = LoggedWhat.Move).entry, change(2).entry))
            read(ChangeLog.merge(ME, listOf(log))).lines().map { it.entryId } shouldBe listOf("2")
        }

        test("a run starts at three, of each kind, and keeps who and kind") {
            read(listOf(change(1), change(2))).shape() shouldBe listOf("day $TODAY", "1", "2")
            val kinds =
                mapOf(
                    TICK to RunKind.Ticked,
                    LoggedWhat.Check(false) to RunKind.Unticked,
                    LoggedWhat.Add(MILK) to RunKind.Added,
                    LoggedWhat.Removal(MILK) to RunKind.Removed,
                )
            kinds.forEach { (what, kind) ->
                val text = read((1..3).map { change(it, what = what, who = Who.Member("anna")) })
                text.shape() shouldBe listOf("day $TODAY", "1+2+3")
                val run = text.rows.last() as LogRow.Run
                run.kind shouldBe kind
                run.who shouldBe Who.Member("anna")
            }
        }

        test("changes without a name from two logs are one run") {
            val changes = (1..3).map { change(it, who = Who.Nobody).copy(logId = if (it == 2) "b" else "a") }
            read(changes).shape() shouldBe listOf("day $TODAY", "1+2+3")
        }

        test("someone else, an Undo, another kind and a list's rename cut a run") {
            val cuts =
                listOf(
                    change(3, who = Who.Nobody),
                    change(3, mark = StepMark.Undo),
                    change(3, what = LoggedWhat.Check(false)),
                    change(3, what = LoggedWhat.ListRenamed("a", "b")),
                )
            cuts.forEach { cut ->
                val text = read(listOf(change(1), change(2), cut, change(4), change(5)))
                text.shape() shouldBe listOf("day $TODAY", "1", "2", "3", "4", "5")
            }
        }

        test("an add that is put back is never part of a run") {
            val adds = (1..3).map { change(it, what = LoggedWhat.Add(MILK), mark = StepMark.Undo) }
            read(adds).shape() shouldBe listOf("day $TODAY", "1", "2", "3")
        }

        test("a run is cut at the phone's midnight, also with the summer time change") {
            // Copenhagen is UTC+1 before 01:00 UTC on 28 March 2027 and UTC+2 after it.
            val times = listOf("2027-03-28T22:00:00Z", "2027-03-28T21:59:00Z", "2027-03-27T23:00:00Z")
            val more = listOf("2027-03-27T22:59:00Z")
            val changes = (times + more).mapIndexed { i, at -> change(i, t(at)) }
            read(changes).shape() shouldBe
                listOf("day 2027-03-29", "0", "day 2027-03-28", "1", "2", "day 2027-03-27", "3")
        }

        test("what is not sent is a day of its own, first, and can be a run") {
            val changes = (1..3).map { change(it, at = null) } + change(4)
            read(changes).shape() shouldBe listOf("day null", "1+2+3", "day $TODAY", "4")
        }

        test("a run of two at the end of what is loaded folds when a third is read") {
            val two = listOf(change(1), change(2))
            read(two, older = true).shape() shouldBe listOf("day $TODAY", "1", "2")
            read(two + change(3), older = true).shape() shouldBe listOf("day $TODAY", "1+2+3+?")
            read(two + change(3)).shape() shouldBe listOf("day $TODAY", "1+2+3")
            read(two + change(3) + change(4, what = LoggedWhat.Unknown), older = true).shape() shouldBe
                listOf("day $TODAY", "1+2+3", "4")
        }

        test("the creator of a shared list gets a divider above what is from before the share") {
            val shared = LogViewer("me", "me", NOON.minusSeconds(200), mapOf("me" to NOON))
            val changes = (1..6).map { change(it) }
            read(changes, viewer = shared).shape() shouldBe
                listOf("day $TODAY", "1+2+3", "only you $TODAY", "4+5+6")
            val dayBefore = change(7, at = NOON.minusSeconds(86_400))
            read(listOf(change(1), dayBefore), viewer = shared).shape() shouldBe
                listOf("day $TODAY", "1", "only you $TODAY", "day ${TODAY.minusDays(1)}", "7")
            // Not on a list that is not shared (any more), and not for another member.
            listOf(shared.copy(members = emptyMap()), shared.copy(me = "anna")).forEach {
                read(changes, viewer = it).shape() shouldBe listOf("day $TODAY", "1+2+3+4+5+6")
            }
        }

        test("the end says where the log starts, or that there may be more") {
            val from = t("2026-12-01T23:30:00Z")
            val first = t("2026-11-20T10:00:00Z")
            val member = LogViewer("me", "anna", from, mapOf("me" to from))
            val one = listOf(change(1))
            val older = ChangeLogPage(one, null, older = true, lookedTo = first)
            LogLines.of(older, ME, false, null, ZONE).end shouldBe LogEnd.More(first)
            val since = LogEnd.SinceShare(LocalDate.of(2026, 12, 2))
            read(one, viewer = member, historyPrivate = true, firstRecord = first).end shouldBe since
            read(emptyList(), viewer = member, historyPrivate = true).end shouldBe since
            val start = LogEnd.SinceStart(LocalDate.of(2026, 11, 20))
            read(one, viewer = member, firstRecord = first).end shouldBe start
            read(one, viewer = member.copy(me = "anna"), historyPrivate = true, firstRecord = first).end shouldBe start
            read(one, viewer = member, firstRecord = NOON).end shouldBe LogEnd.SinceStart(since.date)
            read(one, firstRecord = first).end shouldBe start
            read(one, viewer = member).end shouldBe LogEnd.SinceStart(since.date)
            read(one).end shouldBe LogEnd.SinceStart(null)
            read(emptyList(), firstRecord = first).end shouldBe LogEnd.SinceStart(null)
        }

        test("unfolding every run gives back the changes in their order, and runs are as long as they can be") {
            checkAll(500, Arb.long()) { seed ->
                val rnd = Random(seed)
                val changes = world(rnd)
                val from = NOON.minusSeconds(rnd.nextLong(3_000))
                val viewer = LogViewer("me", "me", from, mapOf("me" to from))
                val rows = read(changes, viewer = viewer).rows
                read(changes, viewer = viewer).lines().map { it.entryId } shouldBe changes.map { it.entry.id }
                val byId = changes.associateBy { it.entry.id }
                rows.filterIsInstance<LogRow.Run>().forEach { run ->
                    (run.lines.size >= 3) shouldBe true
                    run.lines
                        .map { together(byId.getValue(it.entryId), from) }
                        .toSet()
                        .size shouldBe 1
                }
                // Every three neighbours that could be one line are in a run.
                val grouped = changes.map { together(it, from) }
                val longest = grouped.windowed(3).count { it[0] != null && it.toSet().size == 1 }
                rows.filterIsInstance<LogRow.Run>().sumOf { it.lines.size - 2 } shouldBe longest
            }
        }

        test("reading more changes only the run at the end of what was loaded") {
            checkAll(500, Arb.long()) { seed ->
                val rnd = Random(seed)
                val changes = world(rnd)
                val n = rnd.nextInt(changes.size + 1)
                val loaded = read(changes.take(n), older = n < changes.size).rows
                val all = read(changes).rows
                val changed = loaded.indices.firstOrNull { loaded[it] != all.getOrNull(it) } ?: loaded.size
                val tail = loaded.drop(changed)
                val oneRun = tail.size == 1 && tail[0] is LogRow.Run
                val twoSingles = tail.size <= 2 && tail.all { it is LogRow.Single }
                (oneRun || twoSingles) shouldBe true
            }
        }
    })
