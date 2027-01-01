package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.HistoryChange.Add
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Edit
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Remove
import dk.bjarkebjarke.tally.domain.list.HistoryChange.SetHave
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlin.random.Random

// trace: M3-15.2

private const val ME = "me"
private const val ANNA = "anna"
private const val MILK = "Milk"
private const val OAT = "Oat milk"
private const val SKIMMED = "Skimmed"

private fun rename(
    from: String,
    to: String,
) = Edit(ItemFields(from), ItemFields(to))

/** My log in [world] as it is stored: what the entry of each Undo and Redo [named]. */
private class NamedLog(
    val world: World,
) {
    val named = mutableMapOf<String, NamedStep>()

    /** One tap that writes, checked as the server does; [hers]: a name she gave the item, unseen by my phone. */
    fun tap(
        undo: Boolean = true,
        hers: String? = null,
    ): NamedStep? {
        val step = world.stacks().next(redo = !undo) ?: return null
        val name = History.named(step, redo = !undo, world.mine)
        val before = world.mine.toList()
        val plan = if (hers == null) world.tap(undo) else late(step, undo, hers)
        if (plan is StepPlan.Write) checked(step, name, before)
        return name.takeIf { plan is StepPlan.Write }
    }

    /** The entry just written, with this [name], is let in after those from [before] it, and is about [step]. */
    private fun checked(
        step: HistoryStep,
        name: NamedStep,
        before: List<HistoryEntry>,
    ) {
        named[world.last()] = name
        withClue("$name of $step") {
            val other = before.single { it.id == name.before }
            // The rules of M3-08.1.1.1: a Redo never names a change; of M3-08.1.2: late only beside undoes.
            if (name.redo) (other.undoes ?: other.redoes) shouldNotBe null
            if (name.late) (name.redo to name.half) shouldBe (false to ConflictHalf.Other)
            change(world.last()) shouldBe step.id
            before.takeLastWhile { it != other }.none { step.id == (it.undoes ?: it.redoes) } shouldBe true
        }
    }

    private fun late(
        step: HistoryStep,
        undo: Boolean,
        hers: String,
    ): StepPlan {
        val id = step.last.itemId
        val plan = StepPlans.plan(step, world.items[id], world.items.size, ME, OthersSince.NOTHING)
        if (plan !is StepPlan.Write) return plan.also { world.dropped += step.key }
        val now = world.items[id]?.fields?.takeIf { it.name != hers }
        if (now != null) world.by(ANNA, id, Edit(now, now.copy(name = hers)))
        val (undoes, redoes) = if (undo) step.id to null else null to step.id
        world.by(ME, id, plan.change, START) { it.copy(undoes = undoes, redoes = redoes, half = step.half) }
        return plan
    }

    /** The change that the entry [id] is about, as a reader follows the names back (M3.md H2, H5). */
    fun change(id: String): String {
        val name = named[id]
        if (name != null) return if (name.late) name.before else change(name.before)
        // Not written by a tap here: the test says what it is about.
        return world.mine.single { it.id == id }.let { it.undoes ?: it.redoes ?: id }
    }
}

private fun undo(
    before: String,
    half: ConflictHalf? = null,
    late: Boolean = false,
) = NamedStep(redo = false, before, half, late)

private fun World.last() = mine.last().id

class NamedStepTest :
    FunSpec({
        test("H2: a plain change undone and redone twice: each step names the one before it, not the change") {
            val world = World()
            val stored = NamedLog(world)
            var before = world.by(ME, MILK, SetHave(true)).id
            for (undo in listOf(true, false, true, false, true)) {
                stored.tap(undo) shouldBe NamedStep(redo = !undo, before, half = null, late = false)
                world.last() shouldNotBe before
                before = world.last()
            }
        }

        test("H5: the two Undos and two Redos of a conflict name each other in turn, with their half") {
            val world = World()
            val stored = NamedLog(world)
            world.by(ANNA, MILK, rename(MILK, OAT))
            var before = world.offline(rename(MILK, SKIMMED))
            val (other, below) = ConflictHalf.Other to ConflictHalf.Before
            for ((undo, half) in listOf(true to other, true to below, false to below, false to other, true to other)) {
                stored.tap(undo) shouldBe NamedStep(redo = !undo, before, half, late = false)
                before = world.last()
            }
            world.name() shouldBe OAT
        }

        test("H2: of a conflict the last entry of a step is not what the next one names, as each half has its own") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            val mine = world.offline(rename(MILK, SKIMMED))
            world.tap()
            val step = world.stacks().next(redo = false)!!
            step.last.id shouldBe mine
            History.named(step, redo = false, world.mine).before shouldBe world.last()
        }

        test("H5: the Undo after an early Undo of a removal in conflict names that one, not the removal") {
            val world = World()
            val seen = world.values(MILK)
            world.by(ANNA, MILK, rename(MILK, OAT))
            val mine = world.offline(Remove(seen, mine = false))
            val early = world.offline(Add(seen), undoes = mine)
            val step = world.stacks().next(redo = false)!!
            step.last.id shouldBe mine
            History.named(step, redo = false, world.mine) shouldBe undo(early, ConflictHalf.Other)
        }

        // trace: M3-15.2 ITEM-07.1
        test("H2: my add that came back with an Undo of a removal: its Undo names the Undo of the add, not that one") {
            val world = World().play("1 ->Milk; 2 Milk>-; 2 ->Milk U3; 2 Milk>- U2; 3 ->Milk U3")
            val stored = NamedLog(world)
            world.stacks().next(redo = false)!!.run { id to last.id } shouldBe ("2" to "6")
            stored.tap() shouldBe undo("5")
            world.text() shouldBe "-"
            stored.tap(undo = false) shouldBe NamedStep(redo = true, "7", half = null, late = false)
            world.text() shouldBe MILK
        }

        test("H5: the Undo of a late Undo or Redo that replaced hers says so once; the steps after it do not") {
            for (redo in listOf(false, true)) {
                val world = World()
                val stored = NamedLog(world)
                val mine = world.by(ME, MILK, rename(MILK, SKIMMED)).id
                if (redo) stored.tap() shouldBe undo(mine)
                val now = world.name()
                world.by(ANNA, MILK, rename(now, OAT))
                val late =
                    if (redo) {
                        world.offline(rename(MILK, SKIMMED), redoes = mine)
                    } else {
                        world.offline(rename(SKIMMED, MILK), undoes = mine)
                    }
                stored.tap() shouldBe undo(late, ConflictHalf.Other, late = true)
                world.name() shouldBe OAT
                val undo = world.last()
                stored.tap(undo = false) shouldBe NamedStep(redo = true, undo, ConflictHalf.Other, late = false)
                stored.tap() shouldBe undo(world.mine[world.mine.size - 2].id, ConflictHalf.Other)
            }
        }

        test("H2: an Undo of the change below a late Redo of it names that Redo too, and is not late") {
            val history = "1 Milk>Skimmed/1980; 2 Skimmed/1980>Milk U2; Anna Milk>Oat; 3 Milk>Skimmed/1980 R2"
            val world = World().play(history)
            val steps = world.stacks().undo
            steps.map { it.id } shouldBe listOf("2", "5")
            steps.map { History.named(it, redo = false, world.mine.reversed()) } shouldBe
                listOf(undo("5"), undo("5", ConflictHalf.Other, late = true))
        }

        test("H2: a step not sent yet is the last one; of two Undos by my phones the later; others do not count") {
            val world = World()
            val mine = world.by(ME, MILK, SetHave(true))
            val undos = listOf("b", "a").map { mine.copy(id = it, at = mine.at!!.plusMillis(5), undoes = mine.id) }
            val unsent = undos.first().copy(id = "0", at = null)
            val other = mine.copy(id = "z", at = null)
            val step = HistoryStep(mine.id, undos.last())
            val before = { log: List<HistoryEntry> -> History.named(step, redo = true, log + mine + other).before }
            before(undos) shouldBe "b"
            before(undos + unsent) shouldBe "0"
        }

        // A step of a late Undo with nothing of hers left to show has no half, but a stored late cannot say so.
        test("H5: a late Undo is named with the half Other, as it is read back, also when its step has none") {
            val history = "1 ->Milk; Anna Milk>Oat; 2 Milk>- U2; 2 ->Milk R2; Anna Milk>Soy; 2 Milk>- U2"
            val world = World().play(history)
            val steps = world.stacks().undo
            steps.map { it.id to it.half } shouldBe listOf("4" to null, "7" to ConflictHalf.Other)
            steps.map { History.named(it, redo = false, world.mine) } shouldBe
                listOf("4", "7").map { undo(it, ConflictHalf.Other, late = true) }
        }
    })

/** Apart, so that PIT runs the quick tests above on a mutant without these random histories (#1770). */
class NamedStepRandomTest :
    FunSpec({
        // NamedLog.tap checks each step.
        test("random changes of two people, seen or not: a reader finds the change of each step by the names") {
            val steps = mutableListOf<NamedStep>()
            checkAll(500, Arb.long()) { seed ->
                val rnd = Random(seed)
                val world = World(MILK, "B")
                val stored = NamedLog(world)
                when (rnd.nextInt(3)) { // what my phones did before they saw each other
                    0 -> world.land(List(2) { offlinePhone(rnd) }, rnd)

                    1 -> world.play("1 ->Milk; 2 Milk>-; 2 ->Milk U3; 2 Milk>- U2; 3 ->Milk U3")
                }
                repeat(25) { n ->
                    when (rnd.nextInt(8)) {
                        0 -> {
                            world.randomChange(ME, rnd)
                        }

                        1, 2 -> {
                            world.randomChange(ANNA, rnd)
                        }

                        3 -> {
                            world.items.keys.randomOrNull(rnd)?.let { id ->
                                val was = world.values(id).fields // two blind renames: hers lands first
                                world.by(ANNA, id, Edit(was, was.copy(name = "Hers $n")))
                                world.by(ME, id, Edit(was, was.copy(name = "Mine $n")), START)
                            }
                        }

                        else -> {
                            val hers = listOf("A", "B", "C", null, null, null).random(rnd)
                            stored.tap(undo = rnd.nextInt(3) > 0, hers)?.let { steps += it }
                        }
                    }
                }
            }
            // The runs reach each kind often, or the property checks less than it says.
            steps.count { it.redo } shouldBeGreaterThan 300
            steps.count { it.half == ConflictHalf.Before } shouldBeGreaterThan 100
            steps.count { it.late } shouldBeGreaterThan 100
        }
    })
