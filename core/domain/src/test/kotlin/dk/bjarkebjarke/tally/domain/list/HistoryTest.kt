package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.HistoryChange.Add
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Edit
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Remove
import dk.bjarkebjarke.tally.domain.list.HistoryChange.SetHave
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.time.Instant
import kotlin.random.Random

// ITEM-07.3 in part: the fold takes my entries only, so someone else's change cannot end my redo.
// trace: M3-02 ITEM-06.2 ITEM-06.4 ITEM-07.2 ITEM-07.3 ITEM-07.4
// trace: M3-27 SYNC-04.1 SYNC-04.4

private const val ME = "me"
private const val ANNA = "anna"
private const val MILK = "Milk"
private const val OAT = "Oat milk"
private const val SKIMMED = "Skimmed"

private fun rename(
    from: String,
    to: String,
) = Edit(ItemFields(from), ItemFields(to))

/** An entry on Milk or Bread by the change it is about: `a` on Milk, `b` and `c` on Bread. */
private fun entry(
    id: String,
    at: Int?,
    undoes: String? = null,
    redoes: String? = null,
): HistoryEntry {
    val item = if ((undoes ?: redoes ?: id).last().code % 4 < 2) "Milk" else "Bread"
    return HistoryEntry(id, at?.let { Instant.ofEpochMilli(it.toLong()) }, item, SetHave(true), undoes, redoes)
}

/** The ids on the two stacks after [entries], each as one text. */
private fun stacksOf(
    vararg entries: HistoryEntry,
    dropped: Set<String> = emptySet(),
) = History.stacks(entries.toList(), dropped).let { all ->
    listOf(all.undo, all.redo).map { it.joinToString("") { s -> s.id } }
}

/** My log as the buttons write it, beside [undo] and [redo], a plain editor's two stacks. */
private class Editor(
    val rnd: Random,
) {
    val log = mutableListOf<HistoryEntry>()
    val undo = mutableListOf<HistoryStep>()
    val redo = mutableListOf<HistoryStep>()

    /** A change, an Undo or a Redo, sometimes in the millisecond of the one before (the ids keep the order, H7). */
    fun step() {
        val id = log.size.toString().padStart(3, '0')
        val at =
            (
                log
                    .lastOrNull()
                    ?.at
                    ?.toEpochMilli()
                    ?.toInt() ?: 0
            ) + rnd.nextInt(2)
        val kind = rnd.nextInt(5)
        when {
            kind < 2 && undo.isNotEmpty() -> {
                val step = undo.removeLast().id
                redo += HistoryStep(step, entry(id, at, undoes = step).also { log += it })
            }

            kind == 2 && redo.isNotEmpty() -> {
                val step = redo.removeLast().id
                undo += HistoryStep(step, entry(id, at, redoes = step).also { log += it })
            }

            else -> {
                undo += HistoryStep(id, entry(id, at).also { log += it })
                redo.clear()
            }
        }
    }
}

/** [entry] on this list too, with its id and time; false if its item is gone, or is there already for an add. */
private fun World.land(
    who: String,
    entry: HistoryEntry,
): Boolean {
    if ((entry.change is Add) == (entry.itemId in items)) return false
    clock = entry.at!!.toEpochMilli().toInt() - 1
    by(who, entry.itemId, entry.change) { entry }
    return true
}

/**
 * Anna and two phones of mine that are offline at times: each changes, undoes and redoes what it knows of, [times] in
 * all, after what is in [world], which both my phones have seen.
 */
internal fun twoPhones(
    rnd: Random,
    world: World = World(),
    times: Int = rnd.nextInt(4, 20),
): World {
    val start = (world.mine + world.annas).mapNotNull { it.at }.maxOrNull()
    val seen = arrayOf(start, start)
    val own = List(2) { mutableSetOf<String>() }
    repeat(times) {
        val phone = rnd.nextInt(3) // 2: Anna
        if (phone == 2) return@repeat world.randomChange(ANNA, rnd)
        if (rnd.nextInt(3) == 0) seen[phone] = Instant.ofEpochMilli(world.clock.toLong())
        val base = seen[phone]
        val view = World()
        listOf(ME to world.mine, ANNA to world.annas)
            .flatMap { (who, log) -> log.map { entry -> who to entry } }
            .filter { (_, entry) -> entry.id in own[phone] || (base != null && entry.at!! <= base) }
            .sortedBy { (_, entry) -> entry.at }
            .forEach { (who, entry) -> view.land(who, entry) }
        val known = view.mine.size
        if (rnd.nextBoolean()) view.tap(undo = rnd.nextInt(3) > 0) else view.randomChange(ME, rnd)
        val made = view.mine.drop(known).singleOrNull() ?: return@repeat
        val id = "${world.clock + 1}"
        val landed = world.land(ME, made.copy(id = id, at = Instant.ofEpochMilli(id.toLong()), base = base))
        if (landed) own[phone] += id
    }
    return world
}

/** The same, or often after a history in which steps wrote over each other for ever, and with some Undos at the end. */
private fun anyTwoPhones(rnd: Random): World {
    if (rnd.nextInt(3) > 0) return twoPhones(rnd)
    val world = twoPhones(rnd, World().play(stepsRunOutHistories.random(rnd)), times = rnd.nextInt(4))
    return world.also { repeat(rnd.nextInt(8)) { _ -> it.tap() } }
}

/** Not a tick, and an add only if one of [entries] undid it. */
private fun HistoryEntry.canConflict(entries: List<HistoryEntry>) =
    change !is SetHave && (change !is Add || entries.any { it.undoes == id })

/** What I did to the item of [redo] from the change that it puts on again up to it: that may stay above it. */
private fun List<HistoryEntry>.under(redo: HistoryEntry) =
    takeWhile { it != redo }.dropWhile { it.id != redo.redoes }.filter { it.itemId == redo.itemId }

/** What this step takes back, beside its entries: of an edit only the fields that it changes. */
private fun HistoryStep?.means(): Any? {
    val edit = this?.change as? Edit ?: return this
    return copy(reverses = null) to edit.fields.map { Triple(it, edit.before[it], edit.after[it]) }
}

class HistoryTest :
    FunSpec({
        test("the stacks: a new change ends the redo, a double Undo or Redo counts once, no entries: both empty") {
            val (a, undoA) = entry("a", 1) to entry("u", 3, undoes = "a")
            stacksOf() shouldBe listOf("", "")
            stacksOf(a, entry("b", 2)) shouldBe listOf("ab", "")
            stacksOf(a, entry("b", 2), undoA) shouldBe listOf("b", "a")
            stacksOf(a, entry("b", 2), undoA, entry("v", 4, undoes = "b")) shouldBe listOf("", "ab")
            stacksOf(a, entry("b", 2), undoA, entry("v", 4, undoes = "a")) shouldBe listOf("b", "a")
            stacksOf(a, undoA, entry("r", 4, redoes = "a"), entry("s", 5, redoes = "a")) shouldBe listOf("a", "")
            stacksOf(a, undoA, entry("c", 4)) shouldBe listOf("c", "")
            // My other phone's second Undo lands after the new change that ended the redo: the redo stays ended.
            stacksOf(a, undoA, entry("c", 4), entry("v", 5, undoes = "a")) shouldBe listOf("c", "")
            // My other phone's Redo lands after the new change that ended it: it wrote the item, so it can be undone.
            stacksOf(a, undoA, entry("c", 4), entry("r", 5, redoes = "a")) shouldBe listOf("ca", "")
            // The step counts from the first of two Undos, so what someone wrote between them is seen.
            val stacks = History.stacks(listOf(a, undoA, entry("v", 5, undoes = "a")))
            stacks.redo shouldBe listOf(HistoryStep("a", undoA))
            val redoA = entry("r", 4, redoes = "a")
            History.stacks(listOf(a, undoA, redoA, entry("s", 5, redoes = "a"))).undo shouldBe
                listOf(HistoryStep("a", redoA))
        }

        test("the order: by time, then id, and what the server has not confirmed last") {
            stacksOf(entry("a", null), entry("0", null), entry("c", 2), entry("b", 2), entry("d", 1)) shouldBe
                listOf("dbc0a", "")
        }

        test("an Undo or Redo of an unknown change does nothing, and says what is missing") {
            val odd = listOf(entry("u", 2, undoes = "x"), entry("r", 3, redoes = "y"), entry("v", 4, undoes = "u"))
            stacksOf(entry("a", 1), *odd.toTypedArray()) shouldBe listOf("a", "")
            stacksOf(entry("a", 1), entry("r", 2, redoes = "a")) shouldBe listOf("a", "")
            History.stacks(odd).unknown shouldBe setOf("x", "y")
            // The notes of an open list: Anna had ticked first, so my tick `x` was refused, but its Undo not yet.
            val whole = listOf(entry("a", 1), entry("u", 2, undoes = "x"), entry("b", 3))
            stacksOf(*whole.toTypedArray()) shouldBe listOf("ab", "")
            History.stacks(whole).unknown shouldBe setOf("x")
        }

        test("a dropped step is on neither stack till an entry of mine writes its change again") {
            val (a, undoA) = entry("a", 1) to entry("u", 3, undoes = "a")
            stacksOf(a, entry("b", 2), dropped = setOf("b")) shouldBe listOf("a", "")
            stacksOf(a, undoA, dropped = setOf("u")) shouldBe listOf("", "")
            // Dropped here as Anna had changed it, but my other phone's Undo, made before it saw that, lands later.
            stacksOf(a, undoA, dropped = setOf("a")) shouldBe listOf("", "a")
            val redoA = entry("r", 4, redoes = "a")
            stacksOf(a, undoA, redoA, dropped = setOf("r")) shouldBe listOf("", "")
            stacksOf(a, undoA, redoA, dropped = setOf("a")) shouldBe listOf("a", "")
        }

        // The newest entries of a longer log (H7, M3-16): all of them undone, older ones still to undo.
        test("the newest entries of ticks give the redo, and no undo does not say that nothing is left") {
            val log = listOf(entry("a", 1), entry("b", 2), entry("u", 3, undoes = "b"))
            stacksOf(*log.toTypedArray()) shouldBe listOf("a", "b")
            stacksOf(log[1], log[2]) shouldBe listOf("", "b")
            History.stacks(log.drop(1)).unknown shouldBe emptySet()
            History.stacks(log.drop(2)).unknown shouldBe setOf("b")
        }

        // The base of the late change is the older tick: the newest 22 entries go back to it, 21 are one too few.
        test("20 ticks after a change of mine, a late one of my other phone: Undo is right back to its base") {
            val milk = World().values(MILK)
            val (toOat, skimmed) = rename(MILK, OAT) to rename(MILK, SKIMMED)
            for ((first, late, right) in listOf(
                Triple(toOat, skimmed, rename(OAT, SKIMMED)),
                Triple(SetHave(true), Remove(milk, mine = false), Remove(milk.copy(have = true), mine = false)),
            )) {
                val others = List(20) { "$it" }
                val world = World(MILK, "Bread", *others.toTypedArray())
                world.by(ME, "Bread", SetHave(true))
                val base = world.clock
                world.by(ME, MILK, first)
                others.forEach { world.by(ME, it, SetHave(true)) }
                world.by(ME, MILK, late, base)
                for ((count, change) in listOf(20 to late, 21 to late, 22 to right, 23 to right)) {
                    val stacks = History.stacks(world.mine.takeLast(count), others = emptyMap())
                    withClue("the newest $count") { stacks.next(redo = false)?.change shouldBe change }
                    stacks.unknown shouldBe emptySet()
                }
            }
        }

        test("a later change that is undone counts too: my other phone's removal, taken back unseen, hides its step") {
            val world = World(MILK, "Bread")
            val milk = world.values(MILK)
            world.by(ME, MILK, rename(MILK, OAT))
            world.by(ME, "Bread", SetHave(true))
            world.offline(Add(milk), undoes = world.offline(Remove(milk, mine = false)))
            val next = { count: Int -> History.stacks(world.mine.takeLast(count), others = emptyMap()).next(false) }
            next(3)?.change shouldBe SetHave(true)
            next(4)?.change shouldBe rename(OAT, MILK)
        }

        test("Redo needs it too: both my phones wrote the same, one wrote on, and the other undid its own unseen") {
            val world = World()
            world.offline(rename(MILK, OAT))
            val mine = world.offline(rename(MILK, OAT))
            world.offline(rename(OAT, SKIMMED))
            world.offline(rename(OAT, MILK), undoes = mine)
            val next = { count: Int -> History.stacks(world.mine.takeLast(count), others = emptyMap()).next(true) }
            next(3)?.change shouldBe rename(OAT, MILK)
            next(4)?.change shouldBe rename(SKIMMED, MILK)
        }

        // The late Redo's own base is after my first rename: from there on, the next Redo would write Mine.
        test("the next step is a late Redo: the entries go back to the bases from the change on that it redid") {
            val late = "3 Mine>Tea; 1 Mine>Milk U3; 4 Tea>Mine U4; Anna Mine>Soy; 4 Mine>Tea R4"
            val world = World().play("1 Milk>Rye; 1 Milk>Mine; $late")
            val others = mapOf(ANNA to world.annas)
            val next = { count: Int -> History.stacks(world.mine.takeLast(count), others = others).next(true)?.change }
            next(5) shouldBe null // as if my Tea had written over that Undo
            next(6) shouldBe rename("Tea", MILK)
        }

        // trace: M3-11.1.3.1
        test("a Redo leaves my other phone's removal above it: the entries go back to the base of that one too") {
            val world = World(MILK, "Bread")
            world.play("1 Milk>Rye/1970; 2 Rye/1970>Mine/1970; 1 Milk>-; Anna ->Mine/1970")
            world.by(ME, "Bread", SetHave(true))
            world.play("2 Mine/1970>Rye/1970 U3; 7 Rye/1970>Mine/1970 R3")
            val others = mapOf(ANNA to world.annas)
            val next = { count: Int -> History.stacks(world.mine.takeLast(count), others = others).next(false)?.last }
            next(5) shouldBe world.mine[3]
            next(6) shouldBe world.mine[2]
        }

        // The random test below found this one, in a longer form.
        // trace: M3-11.1.3.1.1 ITEM-06.2
        test("my add was undone and she put it back: a rename that stands again is next, with older entries read too") {
            val world = World(MILK, "Bread")
            world.by(ME, "Bread", SetHave(true))
            world.play("2 ->Milk; 3 Milk>Tea; 3 Milk>- U3; Anna ->Tea; 4 Tea>Mine; 4 Mine>Tea U7")
            for (count in 5..6) {
                val stacks = History.stacks(world.mine.takeLast(count), others = mapOf(ANNA to world.annas))
                withClue("the newest $count") { stacks.next(redo = false)?.id shouldBe "4" }
            }
        }

        // #1868: the shortest forms of the two histories that the random test below found.
        // trace: M3-29 SYNC-04.1 SYNC-04.3
        test("a value that was back on the list when I made my change: the whole log gives it as the newest do") {
            val year = "1 Milk>Milk/1980; 2 Milk/1980>Rye; 2 Milk/1980>Milk U2; 3 Rye>Milk/1980 U3"
            val hers = "1 Milk>Milk/1980; Anna Milk/1980>Milk; Anna Milk>Milk/1980; 1 Milk/1980>Milk U2"
            val milk = ItemFields(MILK, 1980)
            for ((history, right) in listOf(
                "$year; 1 Milk>Mine; 5 Milk/1980>Mine" to Edit(ItemFields("Mine", 1980), ItemFields("Mine")),
                "$hers; 5 Milk>Milk/1980 U5 Other; 6 Milk/1980>Rye; 6 Rye>Milk/1980 U7; 7 Rye>-" to
                    Remove(World().values(MILK).copy(fields = milk), mine = false),
            )) {
                val world = World().play(history)
                val whole = world.mine.size
                for (count in listOf(whole, if (right is Edit) 2 else 3)) {
                    val stacks = History.stacks(world.mine.takeLast(count), others = mapOf(ANNA to world.annas))
                    withClue("the newest $count of $whole: $history") {
                        stacks.unknown shouldBe emptySet()
                        stacks.next(redo = false)?.change shouldBe right
                    }
                }
            }
        }

        test("an edit's fields are those whose value it changes") {
            val old = ItemFields("Milk", 1979, 2003)
            Edit(old, old).fields shouldBe emptySet()
            Edit(old, old.copy(name = "Oat milk")).fields shouldBe setOf(ItemField.Name)
            Edit(old, old.copy(releaseYear = null)).fields shouldBe setOf(ItemField.ReleaseYear)
            Edit(old, ItemFields("Oat milk", 1980, 2004)).fields shouldBe ItemField.entries.toSet()
            Edit(old, old.copy(reReleaseYear = 2004)).fields shouldBe setOf(ItemField.ReReleaseYear)
        }
    })

/** Apart, so that PIT runs the quick tests above on a mutant without these random histories (#1770). */
class HistoryRandomTest :
    FunSpec({
        test(
            "random: the newest entries of two phones give the next Undo and Redo of the whole log, back to the bases",
        ) {
            var (right, wrong) = 0 to 0
            checkAll(5000, Arb.long()) { seed ->
                val world = anyTwoPhones(Random(seed))
                val others = mapOf(ANNA to world.annas)
                val whole = History.stacks(world.mine, others = others).let { listOf(it.next(false), it.next(true)) }
                for (count in 1..<world.mine.size) {
                    val (older, newest) = world.mine.dropLast(count) to world.mine.takeLast(count)
                    val stacks = History.stacks(newest, others = others)
                    val undo = stacks.next(redo = false)
                    if (undo == null || undo.isLeftOver || stacks.unknown.isNotEmpty()) continue
                    val change = newest.first { it.id == undo.id }.let { it.undoes ?: it.redoes ?: it.id }
                    val since = newest.dropWhile { it.id != change }
                    val about = (since + since.flatMap(newest::under)).map { it.undoes ?: it.redoes ?: it.id }.toSet()
                    val bases = newest.filter { it.id in about && it.canConflict(newest) }.map { it.base }
                    val far = older.none { entry -> bases.any { it == null || entry.at!! > it } }
                    val same = listOf(undo, stacks.next(redo = true)).map { it.means() } == whole.map { it.means() }
                    withClue("$count of ${world.mine} ${world.annas}") { (same || !far) shouldBe true }
                    if (far && undo.half != null) right++
                    if (!same) wrong++
                }
            }
            listOf(right, wrong).forEach { it shouldBeGreaterThan 50 } // about 150 and 270
        }

        test("random changes, Undos and Redos: the stacks are a plain editor's, in any order of arrival") {
            checkAll(500, Arb.long()) { seed ->
                val editor = Editor(Random(seed))
                repeat(25) { editor.step() }
                val stacks = History.stacks(editor.log.shuffled(editor.rnd))
                stacks shouldBe HistoryStacks(editor.undo, editor.redo, emptySet())
                // A second Undo of the same change, from my other phone, right after the first counts once.
                val last = editor.log.last()
                if (last.undoes != null) History.stacks(editor.log + last.copy(id = "999")) shouldBe stacks
            }
        }
    })
