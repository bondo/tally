package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.time.Instant
import kotlin.random.Random

// trace: M3-24.2.1 LIST-08.3 LIST-08.7 LIST-08.8

private fun t(ms: Long): Instant = Instant.ofEpochMilli(ms)

private fun entry(
    n: Int,
    at: Long?,
    what: LoggedWhat = LoggedWhat.Check(true),
) = LogEntry(n.toString().padStart(4, '0'), at?.let(::t), what, "Milk")

private val PEOPLE = listOf("creator", "anna", "bo", "left")

private val MILK = ItemValues(ItemFields("Milk"), have = false, createdAt = null)

/** Every kind of entry that is listed: all of them but a move. */
private val LISTED =
    listOf(
        LoggedWhat.Add(MILK),
        LoggedWhat.Removal(MILK),
        LoggedWhat.Edit(ItemFields("Mlik"), ItemFields("Milk")),
        LoggedWhat.Check(true),
        LoggedWhat.Check(false),
        LoggedWhat.ListRenamed("Shop", "Food"),
        LoggedWhat.Unknown,
    )

/**
 * Random logs of a shared list as any of its people looks at it, with moves, equal times, entries of mine not yet
 * confirmed, logs already closed and people who are no members.
 */
private class MergeWorld(
    seed: Long,
) {
    val rnd = Random(seed)
    private val me = PEOPLE[rnd.nextInt(3)]
    private val historyFrom = rnd.nextInt(60).toLong()
    val viewer =
        LogViewer(
            me,
            "creator",
            t(historyFrom),
            PEOPLE.dropLast(1).filter { it == me || rnd.nextInt(4) > 0 }.associateWith { t(rnd.nextInt(100).toLong()) },
        )
    val logs =
        List(rnd.nextInt(6)) { i ->
            val uid = if (rnd.nextInt(5) == 0) null else PEOPLE[rnd.nextInt(PEOPLE.size)]
            val entries =
                List(rnd.nextInt(30)) { n ->
                    val at = if (uid == me && rnd.nextInt(10) == 0) null else rnd.nextInt(120).toLong()
                    entry(n, at, if (rnd.nextInt(4) == 0) LoggedWhat.Move else LISTED.random(rnd))
                }
            ReadLog("log$i", uid, entries.shuffled(rnd))
        }.shuffled(rnd)
}

/**
 * A plain sort of everything but the moves that [viewer] may be shown, newest first; an example below pins the order.
 */
private fun plain(
    viewer: LogViewer,
    logs: List<ReadLog>,
): List<Pair<String, LogEntry>> =
    logs
        .flatMap { log -> log.entries.map { log.id to it } }
        .filter { (_, e) -> e.what != LoggedWhat.Move }
        .filter { (_, e) ->
            viewer.me == viewer.creator || e.at == null || viewer.historyFrom == null || e.at >= viewer.historyFrom
        }.sortedWith(
            compareBy<Pair<String, LogEntry>, Instant?>(nullsLast()) { it.second.at }
                .thenBy { it.first }
                .thenBy { it.second.id }
                .reversed(),
        )

private fun List<LoggedChange>.lines() = map { it.logId to it.entry }

private fun List<LoggedChange>.ids() = map { it.logId to it.entry.id }

private const val ME = "creator"
private val PRIVATE = LogViewer(ME, ME, t(0), emptyMap())

class ChangeLogTest :
    FunSpec({
        test("the lines are a plain sort of everything but the moves") {
            checkAll(500, Arb.long()) { seed ->
                val world = MergeWorld(seed)
                ChangeLog.merge(world.viewer, world.logs).lines() shouldBe plain(world.viewer, world.logs)
            }
        }

        test("closing any logs changes no line but takes its name") {
            checkAll(500, Arb.long()) { seed ->
                val world = MergeWorld(seed)
                val closed =
                    world.logs
                        .map { it.id }
                        .filter { world.rnd.nextBoolean() }
                        .toSet()
                val before = ChangeLog.merge(world.viewer, world.logs)
                val after =
                    ChangeLog.merge(world.viewer, world.logs.map { if (it.id in closed) it.copy(uid = null) else it })
                after.lines() shouldBe before.lines()
                after.zip(before).forEach { (now, was) ->
                    now.who shouldBe if (now.logId in closed) Who.Nobody else was.who
                }
            }
        }

        test("no change of someone who is no member has a name, but the creator's") {
            checkAll(500, Arb.long()) { seed ->
                val world = MergeWorld(seed)
                ChangeLog.merge(world.viewer, world.logs).forEach { line ->
                    val uid = world.logs.first { it.id == line.logId }.uid
                    if (uid != world.viewer.creator && uid !in world.viewer.members) line.who shouldBe Who.Nobody
                }
            }
        }

        test("no logs, an empty log and a log of moves only") {
            ChangeLog.merge(PRIVATE, emptyList()).shouldBeEmpty()
            ChangeLog.merge(PRIVATE, listOf(ReadLog("a", ME, emptyList()))).shouldBeEmpty()
            ChangeLog.merge(PRIVATE, listOf(ReadLog("a", ME, listOf(entry(1, 1, LoggedWhat.Move))))).shouldBeEmpty()
        }

        test("one log, newest first, whatever order it was read in") {
            val log = ReadLog("a", ME, listOf(entry(1, 5), entry(3, 7), entry(2, 6)))
            ChangeLog.merge(PRIVATE, listOf(log)).ids() shouldBe listOf("a" to "0003", "a" to "0002", "a" to "0001")
        }

        test("equal times in two logs go by log id, then entry id, and unconfirmed ones come first") {
            val logs =
                listOf(
                    ReadLog("a", ME, listOf(entry(1, 5), entry(2, 5), entry(3, null))),
                    ReadLog("b", ME, listOf(entry(1, 5))),
                )
            ChangeLog.merge(PRIVATE, logs).ids() shouldBe
                listOf("a" to "0003", "b" to "0001", "a" to "0002", "a" to "0001")
        }

        test("two logs of mine are both named You") {
            val logs = listOf(ReadLog("a", ME, listOf(entry(1, 1))), ReadLog("b", ME, listOf(entry(1, 2))))
            ChangeLog.merge(PRIVATE, logs).map { it.who } shouldBe listOf(Who.Me, Who.Me)
        }

        test("who left and is back: old changes without a name, new and unconfirmed ones with") {
            val viewer = LogViewer("anna", ME, t(10), mapOf(ME to t(0), "anna" to t(50)))
            val mine = ReadLog("a", "anna", listOf(entry(1, 49), entry(2, 50), entry(3, null)))
            ChangeLog.merge(viewer, listOf(mine)).map { it.who } shouldBe listOf(Who.Me, Who.Me, Who.Nobody)
        }

        test("a list shared again: the creator sees the old without others' names, a member only what is since") {
            val logs =
                listOf(
                    ReadLog("c", ME, listOf(entry(1, 5), entry(2, 30))),
                    ReadLog("a", "anna", listOf(entry(1, 6), entry(2, 20), entry(3, 31))),
                )
            val members = mapOf(ME to t(0), "anna" to t(0), "bo" to t(0))
            val creator = ChangeLog.merge(LogViewer(ME, ME, t(20), members), logs)
            creator.map { it.who } shouldBe
                listOf(Who.Member("anna"), Who.Me, Who.Member("anna"), Who.Nobody, Who.Me)
            val anna = ChangeLog.merge(LogViewer("anna", ME, t(20), members), logs)
            anna.ids() shouldBe listOf("a" to "0003", "c" to "0002", "a" to "0002")
            anna.map { it.who } shouldBe listOf(Who.Me, Who.Member(ME), Who.Me)
        }
    })
