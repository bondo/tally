package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.time.Instant
import kotlin.random.Random

// trace: M3-24.2.2 LIST-08.6

private fun t(ms: Long): Instant = Instant.ofEpochMilli(ms)

private fun entry(
    n: Int,
    at: Long?,
    what: LoggedWhat = LoggedWhat.Check(true),
) = LogEntry(n.toString().padStart(4, '0'), at?.let(::t), what, "Milk")

/** A log as the server holds it, its [entries] in any order. */
private data class Stored(
    val id: String,
    val uid: String?,
    val entries: List<LogEntry>,
    val until: Long? = null,
) {
    val newestFirst =
        entries.sortedWith(compareBy<LogEntry, Instant?>(nullsLast()) { it.at }.thenBy { it.id }.reversed())
}

/** "Show older" tapped again and again, reading [chunk] entries at a time. */
private class LogReader(
    val viewer: LogViewer,
    var stored: List<Stored>,
    val chunk: Int = ChangeLog.READ,
) {
    val got = stored.associate { it.id to 0 }.toMutableMap()
    val reads = mutableMapOf<String, Int>()
    var before = 0

    fun logs() =
        stored.map { log ->
            val readable =
                when (val range = viewer.range(log.uid, log.until?.let(::t))) {
                    LogRange.Whole -> log.newestFirst
                    is LogRange.Since -> log.newestFirst.filter { it.at == null || !it.at.isBefore(range.from) }
                    LogRange.None -> emptyList()
                }
            val n = got.getValue(log.id)
            ReadLog(log.id, log.uid, readable.take(n), log.until?.let(::t), n < readable.size)
        }

    fun now() = ChangeLog.page(viewer, logs(), before, reads)

    /** Reads until the page is done; [onRead] sees each state on the way, the last too. */
    fun load(onRead: (ChangeLogPage) -> Unit = {}): ChangeLogPage {
        var page = now()
        onRead(page)
        var guard = 0
        while (page.next != null) {
            val log = checkNotNull(page.next)
            got[log] = got.getValue(log) + chunk
            reads[log] = (reads[log] ?: 0) + 1
            page = now()
            onRead(page)
            check(guard++ < 100)
        }
        return page
    }

    fun older(): ChangeLogPage {
        before = now().shown.size
        reads.clear()
        return load()
    }

    fun entriesRead() = logs().sumOf { it.entries.size }
}

/** A plain sort of everything but the moves that [viewer] may read, newest first. */
private fun plain(
    viewer: LogViewer,
    stored: List<Stored>,
): List<Pair<String, String>> =
    stored
        .flatMap { log -> log.entries.map { log to it } }
        .filter { (_, e) -> e.what != LoggedWhat.Move }
        .filter { (_, e) ->
            viewer.me == viewer.creator || e.at == null || viewer.historyFrom == null || e.at >= viewer.historyFrom
        }.sortedWith(
            compareBy<Pair<Stored, LogEntry>, Instant?>(nullsLast()) { it.second.at }
                .thenBy { it.first.id }
                .thenBy { it.second.id }
                .reversed(),
        ).map { (log, e) -> log.id to e.id }

private fun ChangeLogPage.ids() = shown.map { it.logId to it.entry.id }

private val PEOPLE = listOf("creator", "anna", "bo", "left")

/** Random logs of a shared list, with moves, equal times, and entries of mine not yet confirmed. */
private class LogWorld(
    seed: Long,
    moves: Boolean = true,
) {
    val rnd = Random(seed)
    val me = PEOPLE[rnd.nextInt(3)]
    val historyFrom = rnd.nextInt(60).toLong()
    val viewer =
        LogViewer(
            me,
            "creator",
            t(historyFrom),
            PEOPLE.dropLast(1).associateWith { t(rnd.nextInt(100).toLong()) },
        )
    val chunk = 1 + rnd.nextInt(12)
    val logs =
        List(1 + rnd.nextInt(5)) { i ->
            val uid = PEOPLE[rnd.nextInt(PEOPLE.size)]
            val moveShare = if (moves) rnd.nextInt(3) * 40 else 0
            val count = rnd.nextInt(if (rnd.nextBoolean()) 8 else 90)
            val entries =
                List(count) { n ->
                    val at = if (uid == me && rnd.nextInt(20) == 0) null else rnd.nextInt(120).toLong()
                    val what = if (rnd.nextInt(100) < moveShare) LoggedWhat.Move else LoggedWhat.Check(true)
                    entry(n, at, what)
                }
            Stored("log$i", uid, entries)
        }

    fun phone() = LogReader(viewer, logs, chunk)
}

/** Closes the logs [which], at a time after all their entries; a log with an unsent entry stays open. */
private fun List<Stored>.close(which: Set<String>) =
    map { log ->
        if (log.id !in which || log.entries.any { it.at == null }) {
            log
        } else {
            log.copy(uid = null, until = (log.entries.maxOfOrNull { it.at!!.toEpochMilli() } ?: 0) + 1)
        }
    }

private const val ME = "creator"
private val PRIVATE = LogViewer(ME, ME, t(0), emptyMap())

class ChangeLogPageTest :
    FunSpec({
        test(
            "what is shown is the newest of a plain sort but the moves, 20 more a page unless a log was read 5 times",
        ) {
            checkAll(300, Arb.long()) { seed ->
                val world = LogWorld(seed)
                val all = plain(world.viewer, world.logs)
                val phone = world.phone()
                var page = phone.load()
                repeat(30) { _ ->
                    page.ids() shouldBe all.take(page.shown.size)
                    if (phone.reads.values.all { it < ChangeLog.READS }) {
                        page.shown.size shouldBe minOf(all.size, phone.before + ChangeLog.PAGE)
                    }
                    page.shown.size shouldBeLessThanOrEqual phone.before + ChangeLog.PAGE
                    phone.reads.values.forEach { it shouldBeLessThanOrEqual ChangeLog.READS }
                    if (!page.older) page.shown.size shouldBe all.size
                    page = phone.older()
                }
            }
        }

        test("without moves every page adds 20") {
            checkAll(300, Arb.long()) { seed ->
                val world = LogWorld(seed, moves = false)
                val all = plain(world.viewer, world.logs)
                val phone = LogReader(world.viewer, world.logs)
                var page = phone.load()
                repeat(20) { _ ->
                    page.ids() shouldBe all.take(minOf(all.size, phone.before + ChangeLog.PAGE))
                    page = phone.older()
                }
            }
        }

        test("no line moves or appears above one already shown when more is read") {
            checkAll(200, Arb.long()) { seed ->
                val phone = LogWorld(seed).phone()
                var last = emptyList<Pair<String, String>>()
                val grows = { page: ChangeLogPage ->
                    page.ids().take(last.size) shouldBe last
                    last = page.ids()
                }
                phone.load(grows)
                repeat(8) { _ ->
                    phone.before = last.size
                    phone.reads.clear()
                    phone.load(grows)
                }
            }
        }

        test("closing logs at any time changes no line but takes its name, and only members are named") {
            checkAll(200, Arb.long()) { seed ->
                val world = LogWorld(seed, moves = false)
                val which =
                    world.logs
                        .map { it.id }
                        .filter { world.rnd.nextBoolean() }
                        .toSet()
                val closed = world.logs.close(which)
                // Full reads: with small ones the 5-read limit can end a page short, closed or not.
                val open = LogReader(world.viewer, world.logs)
                val shut = LogReader(world.viewer, closed)
                val later = LogReader(world.viewer, world.logs)
                open.load()
                shut.load()
                later.load()
                later.stored = closed
                repeat(5) { _ ->
                    val before = open.older().shown
                    for (other in listOf(shut.older(), later.older())) {
                        other.shown.map { it.logId to it.entry } shouldBe before.map { it.logId to it.entry }
                        other.shown.zip(before).forEach { (now, was) ->
                            val gone = closed.first { it.id == now.logId }.uid == null
                            now.who shouldBe if (gone) Who.Nobody else was.who
                        }
                    }
                    before.forEach { line ->
                        val uid = world.logs.first { it.id == line.logId }.uid
                        if (uid == "left") line.who shouldBe Who.Nobody
                    }
                }
            }
        }

        test("the entries read are at most those shown and left out plus one read a log") {
            checkAll(300, Arb.long()) { seed ->
                val world = LogWorld(seed)
                val phone = world.phone()
                var page = phone.load()
                repeat(6) { _ ->
                    val last =
                        page.shown
                            .lastOrNull()
                            ?.entry
                            ?.at
                    val cut =
                        if (page.shown.size == phone.before + ChangeLog.PAGE) last else page.lookedTo ?: Instant.MIN
                    if (cut != null) {
                        val above =
                            world.logs.sumOf { log -> log.entries.count { it.at == null || it.at >= cut } }
                        phone.entriesRead() shouldBeLessThanOrEqual above + phone.chunk * world.logs.size
                    }
                    page = phone.older()
                }
            }
        }

        test("0, 19, 20 and 21 changes, in one log") {
            for (n in listOf(0, 19, 20, 21)) {
                val phone = LogReader(PRIVATE, listOf(Stored("a", ME, List(n) { entry(it, it.toLong()) })))
                val page = phone.load()
                page.shown.size shouldBe minOf(n, 20)
                page.older shouldBe (n > 20)
                page.next shouldBe null
                // Two reads are enough without moves (H20).
                if (n >= 20) phone.got["a"] shouldBe 20
                if (n > 20) phone.older().run { shown.size to older } shouldBe (n to false)
            }
        }

        test("no logs and an empty log") {
            val nothing = ChangeLogPage(emptyList(), null, false, null)
            LogReader(PRIVATE, emptyList()).load() shouldBe nothing
            LogReader(PRIVATE, listOf(Stored("a", ME, emptyList()))).load() shouldBe nothing
        }

        test("my log is read on only down to the share, which I see") {
            val anna = LogViewer("anna", ME, t(50), emptyMap())

            fun page(oldest: Long) =
                ChangeLog.page(anna, listOf(ReadLog("a", "anna", listOf(entry(1, oldest)), more = true)))
            page(49) shouldBe ChangeLogPage(emptyList(), null, false, null)
            page(50).run { next to older } shouldBe ("a" to true)
        }

        test("a closed log is read only if it closed since the share") {
            val anna = LogViewer("anna", ME, t(50), emptyMap())

            fun next(until: Long) = ChangeLog.page(anna, listOf(ReadLog("a", null, emptyList(), t(until), true))).next
            next(49) shouldBe null
            next(50) shouldBe "a"
        }

        test("nothing read of an open log: it is next, and no time has been looked to") {
            val page = ChangeLog.page(PRIVATE, listOf(ReadLog("a", ME, emptyList(), more = true)))
            page shouldBe ChangeLogPage(emptyList(), "a", true, null)
        }

        test("a log of moves only shows nothing and ends") {
            val phone =
                LogReader(PRIVATE, listOf(Stored("a", ME, List(12) { entry(it, it.toLong(), LoggedWhat.Move) })))
            val page = phone.load()
            page.shown.shouldBeEmpty()
            page.older shouldBe false
        }

        test("50 moves in a row are passed in one page, 51 need a second, which starts where the first looked to") {
            for (moves in listOf(49, 50, 51)) {
                val entries = List(moves) { entry(it + 1, it + 1L, LoggedWhat.Move) } + entry(0, 0)
                val phone = LogReader(PRIVATE, listOf(Stored("a", ME, entries)))
                val first = phone.load()
                first.shown.size shouldBe if (moves < 50) 1 else 0
                first.older shouldBe (moves >= 50)
                first.lookedTo shouldBe if (moves < 50) null else t(moves - 49L)
                if (moves >= 50) phone.older().shown.size shouldBe 1
            }
        }

        test("a closed log is read only once the page is down to its until") {
            val recent = Stored("a", ME, List(25) { entry(it, 100L + it) })
            val closed = Stored("b", null, listOf(entry(0, 50)), until = 60)
            val phone = LogReader(PRIVATE, listOf(recent, closed))
            phone.load().shown.size shouldBe 20
            phone.got["b"] shouldBe 0
            phone.older().shown.size shouldBe 26
        }

        test(
            "a closed log that may hold an entry at its until, the same time as another's, is read before that shows",
        ) {
            val logs =
                listOf(
                    ReadLog("a", ME, listOf(entry(1, 5))),
                    ReadLog("b", null, emptyList(), t(5), true),
                )
            ChangeLog.page(PRIVATE, logs).run { shown.size to next } shouldBe (0 to "b")
        }
    })
