package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.HistoryChange.Add
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Remove
import dk.bjarkebjarke.tally.domain.list.HistoryChange.SetHave
import io.kotest.core.spec.IsolationMode
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.time.Instant
import kotlin.random.Random

// trace: M3-26 ITEM-06.3 ITEM-07.1

private const val ME = "me"

/** My tick of Bread and then what I did to Milk, whose delete by an Undo or Redo the server refused (M3.md H4). */
class RefusedStepTest :
    FunSpec({
        val (bread, milk) =
            listOf("Bread", "Milk").map { ListItem(it, it, false, null, null, ME, Instant.EPOCH, Instant.EPOCH, ME) }
        val add = Add(milk.kept(null))
        val remove = Remove(milk.kept(null), mine = true)
        val history = OpenHistory(ME)
        val mine = { item: ListItem, change: HistoryChange, undoes: String?, redoes: String? ->
            history.note(item.id, item.takeIf { change !is Add }, change, undoes, redoes).also(history::settled)
        }
        val refused = { id: String -> history.denied(id).also { history.denied(id, stepped = true) } }
        val steps = { history.stacks().run { undo.map { it.id } to redo.map { it.id } } }
        val none = emptyList<String>()
        val tick = mine(bread, SetHave(true), null, null)

        test("the Undo of an add is dropped, and the next one goes to the change before") {
            val added = mine(milk, add, null, null)
            refused(mine(milk, remove, added, null))
            steps() shouldBe (listOf(tick) to none)
            history.offered.value shouldBe StepsOffered(undo = true)
        }

        test("so is the Undo after a Redo of the add") {
            val added = mine(milk, add, null, null)
            mine(milk, remove, added, null)
            mine(milk, add, null, added)
            refused(mine(milk, remove, added, null))
            steps() shouldBe (listOf(tick) to none)
        }

        test("the Redo of a removal is dropped, the next one goes to the change before, and so does an Undo") {
            val removed = mine(milk, remove, null, null)
            val untick = mine(bread, SetHave(false), null, null)
            mine(bread, SetHave(true), untick, null)
            mine(milk, add, removed, null)
            refused(mine(milk, remove, null, removed))
            steps() shouldBe (listOf(tick) to listOf(untick))
        }

        test("a new change that ended the redo leaves nothing to drop") {
            val removed = mine(milk, remove, null, null)
            mine(milk, add, removed, null)
            val again = mine(milk, remove, null, removed)
            val untick = mine(bread, SetHave(false), null, null)
            refused(again)
            steps() shouldBe (listOf(tick, untick) to none)
        }

        test("a removal of my own that was refused is no step to drop") {
            val added = mine(milk, add, null, null)
            refused(mine(milk, remove, null, null))
            steps() shouldBe (listOf(tick, added) to none)
        }

        test("a tap made while the refusal is checked waits, and goes to the change before") {
            val added = mine(milk, add, null, null)
            val undo = mine(milk, remove, added, null)
            history.denied(undo)
            history.waits.checking(undo)
            val tap = StepTap(history, redo = false)
            tap.waiting()
            tap.known shouldBe false
            history.denied(undo, stepped = true)
            history.waits.checked(undo)
            Triple(tap.known, tap.lost, tap.next?.id) shouldBe Triple(true, null, tick)
        }

        // Property: of all the steps there are once the delete is refused, only the one it took is dropped.
        test("random changes: only the step of the refused delete goes") {
            var dropped = 0
            checkAll(500, Arb.long()) { seed ->
                val rnd = Random(seed)
                val random = OpenHistory(ME)
                val there = mutableSetOf<String>()
                val note = { id: String, undoes: String?, redoes: String? ->
                    val change = if (there.add(id)) add else remove.also { there -= id }
                    random.note(id, null, change, undoes, redoes).also(random::settled)
                }
                repeat(12) {
                    val redo = rnd.nextInt(3) == 0
                    val step = random.stacks().next(redo)?.takeIf { rnd.nextBoolean() }
                    val id = step?.last?.itemId ?: "${rnd.nextInt(3)}"
                    val entry = note(id, step?.id.takeIf { !redo }, step?.id.takeIf { redo })
                    if (step == null || id in there || rnd.nextBoolean()) return@repeat
                    there += id
                    random.denied(entry)
                    val before = random.stacks()
                    random.denied(entry, stepped = true)
                    val after = random.stacks()
                    after.undo shouldBe before.undo.filter { left -> left.id != step.id }
                    after.redo shouldBe before.redo.filter { left -> left.id != step.id }
                    if (after != before) dropped++
                }
            }
            dropped shouldBeGreaterThan 200
        }
    }) {
    override fun isolationMode() = IsolationMode.InstancePerTest
}
