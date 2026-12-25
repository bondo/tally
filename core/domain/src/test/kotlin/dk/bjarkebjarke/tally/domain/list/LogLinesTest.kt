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

// trace: M3-24.3 LIST-08.1 LIST-08.2 LIST-08.4 LIST-08.6 LIST-08.7 LIST-08.8 LIST-08.10
// trace: M3-24.3.1 LIST-08.5 LIST-08.8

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

/** The rows as short words: a day, the divider, a change by its number, or a run with its numbers. */
private fun LogText.shape() =
    rows.map { row ->
        when (row) {
            is LogRow.Day -> "day ${row.date}"
            is LogRow.OnlyYou -> "only you ${row.sharedOn}"
            is LogRow.Single -> row.line.entryId
            is LogRow.Run -> row.lines.joinToString("+") { it.entryId } + if (row.complete) "" else "+?"
        }
    }

private fun LogRow.lines() =
    when (this) {
        is LogRow.Single -> listOf(line)
        is LogRow.Run -> lines
        is LogRow.Day, is LogRow.OnlyYou -> emptyList()
    }

private fun LogText.lines() = rows.flatMap { it.lines() }

/** What two neighbouring changes must share to be in one run; null for one that is never in a run. */
private fun together(
    change: LoggedChange,
    historyFrom: Instant,
): Any? {
    val entry = change.entry
    val what = entry.what
    val kind =
        when {
            entry.mark != null -> null
            what is LoggedWhat.Check -> entry.itemName?.let { "check ${what.have}" }
            what is LoggedWhat.Add -> "add"
            what is LoggedWhat.Removal -> "removal"
            else -> null
        } ?: return null
    val at = entry.at
    return listOf(change.who, kind, at?.atZone(ZONE)?.toLocalDate(), at != null && at < historyFrom)
}

/** Random changes, newest first, also unsent ones and moves, with few kinds and people so that runs are common. */
private fun world(rnd: Random): List<LoggedChange> {
    val whats =
        listOf(TICK, TICK, TICK, LoggedWhat.Check(false), LoggedWhat.Add(MILK), LoggedWhat.Removal(MILK)) +
            listOf(LoggedWhat.Unknown, LoggedWhat.Move)
    var at = NOON
    var what: LoggedWhat = TICK
    return List(rnd.nextInt(40)) { n ->
        at = at.minusSeconds(if (rnd.nextInt(8) == 0) 40_000 else 60)
        if (rnd.nextInt(3) == 0) what = whats.random(rnd)
        val made =
            change(
                n,
                if (n < 3 && rnd.nextInt(4) == 0) null else at,
                what,
                listOf(
                    Who.Me,
                    Who.Me,
                    Who.Me,
                    Who.Me,
                    Who.Me,
                    Who.Nobody,
                    Who.Member("anna"),
                    Who.Member("bo"),
                ).random(rnd),
                if (rnd.nextInt(12) == 0) listOf(StepMark.Undo, StepMark.Redo).random(rnd) else null,
            ).copy(logId = if (rnd.nextBoolean()) "a" else "b")
        if (rnd.nextInt(15) == 0) made.unnamedItem() else made
    }.sortedByDescending { it.entry.at ?: Instant.MAX }
}

/** A creator's shared list, with the share somewhere among the changes of [world]. */
private fun sharedAmong(rnd: Random): LogViewer {
    val from = NOON.minusSeconds(rnd.nextLong(3_000))
    return LogViewer("me", "me", from, mapOf("me" to from))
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
            val undone = change(5, what = LoggedWhat.Add(MILK), mark = StepMark.Undo)
            read(listOf(undone)).lines().single().what shouldBe LineWhat.PutBack(MILK)
            val nameless = change(3, what = LoggedWhat.Unknown).unnamedItem()
            read(listOf(nameless)).lines().single().what shouldBe LineWhat.Changed(null, null, null)
            val tick = change(4).unnamedItem()
            read(listOf(tick)).lines().single().what shouldBe LineWhat.Changed(null, null, null)
        }

        test("a move is never a line") {
            val text = read(listOf(change(1, what = LoggedWhat.Move), change(2)))
            text.lines().map { it.entryId } shouldBe listOf("2")
            val onlyMoves = read(listOf(change(1, what = LoggedWhat.Move)), firstRecord = NOON)
            onlyMoves shouldBe LogText(emptyList(), LogEnd.SinceStart(null))
        }

        test("an Undo of an add is a removal with its mark") {
            val undone = change(1, what = LoggedWhat.Removal(MILK), mark = StepMark.Undo)
            read(listOf(undone)).lines().single() shouldBe
                LogLine("a", "1", undone.entry.at, StepMark.Undo, LineWhat.Removed("Milk"))
        }

        test("each line keeps whose it is") {
            val people = listOf(Who.Me, Who.Member("anna"), Who.Nobody)
            val rows = read(people.mapIndexed { i, who -> change(i, who = who) }).rows
            rows.filterIsInstance<LogRow.Single>().map { it.who } shouldBe people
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

        test("an add keeps its years and check inside a run") {
            val adds = (1..3).map { change(it, what = LoggedWhat.Add(MILK)) }
            read(adds).lines().map { it.what } shouldBe List(3) { LineWhat.Added(MILK) }
        }

        test("changes without a name from two logs are one run") {
            val changes = (1..3).map { change(it, who = Who.Nobody).copy(logId = if (it == 2) "b" else "a") }
            read(changes).shape() shouldBe listOf("day $TODAY", "1+2+3")
        }

        test("someone else, an Undo, a Redo, another kind, a nameless tick and a list's rename cut a run") {
            val cuts =
                listOf(
                    change(3, who = Who.Nobody),
                    change(3, who = Who.Member("anna")),
                    change(3, mark = StepMark.Undo),
                    change(3, mark = StepMark.Redo),
                    change(3, what = LoggedWhat.Check(false)),
                    change(3).unnamedItem(),
                    change(3, what = LoggedWhat.ListRenamed("a", "b")),
                )
            cuts.forEach { cut ->
                val text = read(listOf(change(1), change(2), cut, change(4), change(5)))
                text.shape() shouldBe listOf("day $TODAY", "1", "2", "3", "4", "5")
            }
        }

        test("two members' changes are never one run") {
            val people = listOf("anna", "anna", "bo").mapIndexed { i, uid -> change(i, who = Who.Member(uid)) }
            read(people).shape() shouldBe listOf("day $TODAY", "0", "1", "2")
        }

        test("a move, which is not shown, does not cut a run") {
            val changes = listOf(change(1), change(2), change(3, what = LoggedWhat.Move), change(4))
            read(changes).shape() shouldBe listOf("day $TODAY", "1+2+4")
        }

        test("adds that an Undo put back are never a run") {
            val adds = (1..3).map { change(it, what = LoggedWhat.Add(MILK), mark = StepMark.Undo) }
            read(adds).shape() shouldBe listOf("day $TODAY", "1", "2", "3")
        }

        test("a run is cut at the phone's midnight") {
            // Midnight in Copenhagen in December is at 23:00 UTC.
            val after = (1..3).map { change(it, t("2026-12-09T23:00:00Z").plusSeconds(3L - it)) }
            val before = (4..6).map { change(it, t("2026-12-09T23:00:00Z").minusSeconds(it.toLong())) }
            read(after + before).shape() shouldBe
                listOf("day $TODAY", "1+2+3", "day ${TODAY.minusDays(1)}", "4+5+6")
        }

        test("a run goes over the summer time change") {
            // 01:00 UTC on 28 March 2027: the clock in Copenhagen goes from 02:00 to 03:00.
            val times = listOf("2027-03-28T01:01:00Z", "2027-03-28T01:00:00Z", "2027-03-28T00:59:00Z")
            val changes = times.mapIndexed { i, at -> change(i, t(at)) }
            read(changes).shape() shouldBe listOf("day 2027-03-28", "0+1+2")
        }

        test("days are the phone's, also with the summer time change") {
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
            // A change made at the moment of the share is not from before it.
            val atShare = change(8, at = shared.historyFrom)
            read(listOf(atShare, change(4)), viewer = shared).shape() shouldBe
                listOf("day $TODAY", "8", "only you $TODAY", "4")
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

        test("unfolding every run gives back each change but a move, in order, under its day") {
            checkAll(500, Arb.long()) { seed ->
                val rnd = Random(seed)
                val changes = world(rnd)
                var day: LocalDate? = null
                val got =
                    read(changes, viewer = sharedAmong(rnd)).rows.flatMap { row ->
                        if (row is LogRow.Day) day = row.date
                        row.lines().map { it.entryId to day }
                    }
                got shouldBe
                    changes.filter { it.entry.what != LoggedWhat.Move }.map {
                        it.entry.id to
                            it.entry.at
                                ?.atZone(ZONE)
                                ?.toLocalDate()
                    }
            }
        }

        test("a run is of one kind, person and day, and every three that can be one are") {
            checkAll(500, Arb.long()) { seed ->
                val rnd = Random(seed)
                val changes = world(rnd).filter { it.entry.what != LoggedWhat.Move }
                val viewer = sharedAmong(rnd)
                val from = checkNotNull(viewer.historyFrom)
                val runs = read(changes, viewer = viewer).rows.filterIsInstance<LogRow.Run>()
                val byId = changes.associateBy { it.entry.id }
                runs.forEach { run ->
                    (run.lines.size >= 3) shouldBe true
                    run.lines
                        .map { together(byId.getValue(it.entryId), from) }
                        .toSet()
                        .size shouldBe 1
                }
                val grouped = changes.map { together(it, from) }
                val threes = grouped.windowed(3).count { it[0] != null && it.toSet().size == 1 }
                runs.sumOf { it.lines.size - 2 } shouldBe threes
            }
        }

        test("reading more changes only the run at the end of what was loaded") {
            checkAll(1_000, Arb.long()) { seed ->
                val rnd = Random(seed)
                val changes = world(rnd)
                val viewer = sharedAmong(rnd)
                val n = rnd.nextInt(changes.size + 1)
                val loaded = read(changes.take(n), older = n < changes.size, viewer = viewer).rows
                val all = read(changes, viewer = viewer).rows
                val same = loaded.zip(all).takeWhile { (before, after) -> before == after }.size
                val tail = loaded.drop(same)
                if (tail.isNotEmpty()) {
                    val folded = tail.size == 1 && tail[0] is LogRow.Run
                    val singles = tail.size <= 2 && tail.all { it is LogRow.Single }
                    (folded || singles) shouldBe true
                    // What stands there now is one run that starts with the lines that stood there.
                    val run = all[same] as LogRow.Run
                    val old = tail.flatMap { it.lines() }
                    run.lines.take(old.size) shouldBe old
                    tail.forEach {
                        when (it) {
                            is LogRow.Single -> {
                                it.who shouldBe run.who
                            }

                            is LogRow.Run -> {
                                (it.who to it.kind) shouldBe (run.who to run.kind)
                                it.complete shouldBe false
                            }

                            is LogRow.Day, is LogRow.OnlyYou -> {
                                error("a heading changed: $it")
                            }
                        }
                    }
                }
            }
        }
    })
