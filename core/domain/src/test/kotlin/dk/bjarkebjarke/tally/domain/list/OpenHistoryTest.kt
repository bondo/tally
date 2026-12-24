package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.HistoryChange.Add
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Edit
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Remove
import dk.bjarkebjarke.tally.domain.list.HistoryChange.SetHave
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.time.Instant
import kotlin.random.Random

// trace: M3-04 ITEM-06.1 ITEM-06.3 ITEM-06.4 ITEM-06.5 ITEM-07.1 ITEM-07.2 ITEM-07.3

private const val ME = "me"
private const val ANNA = "anna"
private const val MILK = "Milk"
private const val OAT = "Oat milk"

private fun time(n: Int) = Instant.ofEpochMilli(n.toLong())

/**
 * An open list on my phone: [items] is its copy, and each write of it queues what the phone's main thread gets, in
 * order: the snapshot and, for a write of mine, that it is settled. [hers]: when Anna last wrote what, by the clock.
 */
private class OpenPhone(
    vararg names: String = arrayOf(MILK),
) {
    val history = OpenHistory(ME)
    val items = names.associateWith { ListItem(it, it, false, null, null, ANNA, time(0), time(0), ANNA) }.toMutableMap()
    val hers = mutableMapOf<Pair<String, ItemField?>, Int>()
    val wrote = mutableMapOf<String, Int>()
    private val queue = ArrayDeque<() -> Unit>()
    private var clock = 0

    fun state() = items.mapValues { it.value.values }

    fun undo() = history.stacks().undo

    /** The next [n] things in the queue reach the history. */
    fun deliver(n: Int = queue.size) = repeat(minOf(n, queue.size)) { queue.removeFirst()() }

    private fun write(
        who: String,
        id: String,
        change: HistoryChange,
    ) {
        val at = time(++clock)
        val now = items.remove(id)
        val next =
            when (change) {
                is Remove -> null
                is Add -> change.item
                is Edit -> now!!.values.copy(fields = now.values.fields.with(change.fields, change.after))
                is SetHave -> now!!.values.copy(have = change.have)
            }
        if (next != null) {
            val (name, release, reRelease) = next.fields
            val by = if (now == null) who else now.createdBy
            items[id] = ListItem(id, name, next.have, release, reRelease, by, next.createdAt ?: at, at, who)
        }
        val shown = items.toMap()
        queue += { history.seen { ids -> shown.values.filter { it.id in ids } } }
    }

    fun mine(
        id: String,
        change: HistoryChange,
        undoes: String? = null,
        redoes: String? = null,
    ) {
        val entry = history.note(id, items[id], change, undoes, redoes)
        write(ME, id, change)
        wrote[entry] = clock
        queue += { history.settled(entry) }
    }

    fun anna(
        id: String,
        change: HistoryChange,
    ) {
        write(ANNA, id, change)
        written(change).forEach { hers[id to it] = clock }
    }

    /** One tap on Undo or Redo, which the phone answers after what is queued; null: the button is off. */
    fun tap(redo: Boolean = false): StepPlan? {
        deliver()
        val stacks = history.stacks()
        val step = (if (redo) stacks.redo else stacks.undo).lastOrNull() ?: return null
        val id = step.last.itemId
        val plan = history.plan(step, items[id], items[id]?.createdAt, items.size)
        val since = { slot: ItemField? -> (hers[id to slot] ?: 0) > wrote.getValue(step.last.id) }
        if (plan is StepPlan.Write) {
            withClue("$plan of $step over her") { written(plan.change).none(since) shouldBe true }
            mine(id, plan.change, step.id.takeIf { !redo }, step.id.takeIf { redo })
        } else {
            withClue("$plan of $step, an item she left alone") { (ItemField.entries + null).any(since) shouldBe true }
            withClue("$step, dropped") { history.stacks().run { undo + redo }.none { it == step } shouldBe true }
        }
        return plan
    }

    fun random(
        who: String,
        rnd: Random,
    ) {
        val id = listOf("A", "B", "C").random(rnd)
        val now = items[id]
        val values = ItemValues(ItemFields("$id${rnd.nextInt(3)}", rnd.nextInt(1979, 1981)), rnd.nextBoolean(), null)
        val change =
            when {
                now == null -> Add(values)
                rnd.nextInt(5) == 0 -> Remove(now.values, now.createdBy == who)
                rnd.nextBoolean() -> SetHave(!now.have)
                else -> Edit(now.values.fields, values.fields).takeIf { it.fields.isNotEmpty() } ?: return
            }
        if (who == ME) mine(id, change) else anna(id, change)
    }
}

private fun rename(
    from: String,
    to: String,
) = Edit(ItemFields(from), ItemFields(to))

class OpenHistoryTest :
    FunSpec({
        test("each kind of change is taken back and put on again, newest first, till the buttons are off") {
            val phone = OpenPhone(MILK, "Bread")
            val states = mutableListOf(phone.state())
            phone.tap() shouldBe null
            listOf(
                "new" to Add(ItemValues(ItemFields("Rye", 2001), true, null)),
                MILK to rename(MILK, OAT),
                MILK to SetHave(true),
                MILK to Remove(ItemValues(ItemFields(OAT), true, time(0)), mine = false),
            ).forEach { (id, change) ->
                phone.mine(id, change)
                states += phone.state()
            }
            states.dropLast(1).reversed().forEach {
                phone.tap().shouldBeInstanceOf<StepPlan.Write>()
                phone.state() shouldBe it
            }
            phone.tap() shouldBe null
            phone.anna("Bread", SetHave(true)) // hers does not end my redo
            states.replaceAll { it + ("Bread" to phone.items.getValue("Bread").values) }
            states.drop(1).forEach {
                phone.tap(redo = true).shouldBeInstanceOf<StepPlan.Write>()
                phone.state() shouldBe it // the item I added has its own createdAt again
            }
            phone.tap(redo = true) shouldBe null
            phone.tap()
            phone.mine("Bread", SetHave(false)) // a new one of mine does
            phone.tap(redo = true) shouldBe null
        }

        // M3.md H4 (a) and (b)
        test("her tick stays when my rename goes back, also when she ticked as I had") {
            val phone = OpenPhone()
            phone.mine(MILK, rename(MILK, OAT))
            phone.anna(MILK, SetHave(true))
            phone.tap().shouldBeInstanceOf<StepPlan.Write>()
            phone.items.getValue(MILK).let { it.name to it.have } shouldBe (MILK to true)
            val second = OpenPhone()
            second.mine(MILK, SetHave(true))
            second.anna(MILK, SetHave(false))
            second.anna(MILK, SetHave(true))
            second.mine(MILK, rename(MILK, OAT))
            second.tap().shouldBeInstanceOf<StepPlan.Write>()
            second.tap() shouldBe StepPlan.ChangedSince
            second.items.getValue(MILK).let { it.name to it.have } shouldBe (MILK to true)
            second.tap() shouldBe null // dropped
        }

        test("only the time of her write moved: the whole item counts as changed") {
            val phone = OpenPhone()
            phone.mine(MILK, rename(MILK, OAT))
            phone.deliver()
            val item = phone.items.getValue(MILK)
            val step = phone.undo().single()
            val plan = { now: ListItem -> phone.history.plan(step, now, null, 1) }
            plan(item.copy(updatedAt = time(8))).shouldBeInstanceOf<StepPlan.Write>()
            // Taking her uid off the item when she left does not move the time (M2.md L6).
            plan(item.copy(updatedAt = time(8), updatedBy = null)).shouldBeInstanceOf<StepPlan.Write>()
            plan(item.copy(updatedAt = time(9), updatedBy = ANNA)) shouldBe StepPlan.ChangedSince
            phone.undo() shouldBe emptyList()
        }

        test("my writes are mine with late snapshots and with none till later, and only their items are read") {
            for (late in listOf(true, false)) {
                val history = OpenHistory(ME)
                val seen = { now: ListItem -> history.seen { ids -> listOf(now).also { ids shouldBe setOf(MILK) } } }
                val before = OpenPhone().items.getValue(MILK).copy(updatedBy = ME)
                val mine = before.copy(name = OAT, updatedAt = time(5))
                val both = mine.copy(have = true)
                val first = history.note(MILK, before, rename(MILK, OAT))
                if (late) seen(before)
                val second = history.note(MILK, mine, SetHave(true))
                if (late) listOf(mine, both).forEach(seen)
                history.settled(first)
                history.settled(second)
                seen(both)
                val plans = history.stacks().undo.map { history.plan(it, both, null, 1) is StepPlan.Write }
                plans shouldBe listOf(true, true)
            }
        }

        test("what she wrote before my change does not count, also when its snapshot comes after I made mine") {
            val phone = OpenPhone()
            phone.mine(MILK, SetHave(true))
            phone.deliver()
            phone.anna(MILK, rename(MILK, OAT))
            phone.mine(MILK, rename(OAT, "Rye"))
            phone.tap().shouldBeInstanceOf<StepPlan.Write>()
        }

        test("her changes below a write of mine that the server has not confirmed count as hers") {
            for (waits in listOf(true, false)) { // false: also what my other phone changes
                val phone = OpenPhone()
                phone.mine(MILK, SetHave(true))
                phone.deliver()
                val ticked = phone.items.getValue(MILK)
                val seen = { now: ListItem -> phone.history.seen { listOf(now) } }
                val second = phone.history.note(MILK, ticked, rename(MILK, OAT))
                if (!waits) phone.history.settled(second)
                seen(ticked.copy(name = OAT, have = false)) // unticked by her, but the copy's last write is mine
                if (waits) phone.history.settled(second)
                val third = phone.history.note(MILK, ticked, Edit(ItemFields(OAT), ItemFields(OAT, 2001)))
                val now = ticked.copy(name = OAT, releaseYear = 2001) // and ticked again
                seen(now)
                phone.history.settled(third)
                val plans = phone.undo().map { phone.history.plan(it, now, null, 1) }
                plans.map { it is StepPlan.Write } shouldBe listOf(false, true, true)
            }
        }

        test("a snapshot that waits for a write of mine counts, also when another follows") {
            val phone = OpenPhone()
            val milk = phone.items.getValue(MILK)
            phone.mine(MILK, SetHave(true))
            phone.deliver()
            val hers = milk.copy(name = OAT, have = true, updatedAt = time(8)) // ticked before mine, which is denied
            phone.items[MILK] = hers
            phone.mine(MILK, Edit(ItemFields(OAT), ItemFields(OAT, 2001)))
            listOf(milk.copy(updatedBy = ME), hers).forEach { now -> phone.history.seen { listOf(now) } }
            phone.deliver()
            val plans = phone.undo().map { phone.history.plan(it, phone.items[MILK], null, 1) }
            plans.map { it is StepPlan.Write } shouldBe listOf(false, true)
        }

        test("an item she removed and put back is not mine to change, nor does mine come back over hers") {
            val phone = OpenPhone(MILK, "Bread")
            val milk = phone.items.getValue(MILK).values
            phone.mine(MILK, SetHave(true))
            phone.deliver()
            phone.anna(MILK, Remove(milk, mine = true))
            phone.anna(MILK, Add(milk.copy(fields = ItemFields(OAT), have = true)))
            phone.mine(MILK, Remove(phone.items.getValue(MILK).values, mine = false)) // before her snapshots come
            phone.tap().shouldBeInstanceOf<StepPlan.Write>()
            phone.tap() shouldBe StepPlan.ChangedSince
            phone.mine("Bread", Remove(phone.items.getValue("Bread").values, mine = false))
            phone.anna("Bread", Add(milk))
            phone.anna("Bread", Remove(milk, mine = true))
            phone.tap() shouldBe StepPlan.ChangedSince
            phone.items.keys shouldBe setOf(MILK)
        }

        // trace: M3-04 ITEM-06.7 ITEM-06.8
        test("on a full list a removal stays on the stack until there is room") {
            val phone = OpenPhone()
            val milk = phone.items.getValue(MILK).values
            phone.mine(MILK, Remove(milk, mine = true))
            phone.deliver()
            val step = phone.undo().single()
            phone.history.plan(step, null, null, CountedWrites.MAX_ITEMS) shouldBe StepPlan.ListFull
            phone.undo() shouldBe listOf(step)
            val back = phone.history.plan(step, null, null, 0).shouldBeInstanceOf<StepPlan.Write>()
            back.change to back.createdBy shouldBe (Add(milk) to ME)
        }

        // OpenPhone.tap checks each write against the record of hers.
        test("random changes of two people, snapshots late: no step writes what she wrote since") {
            val plans = mutableListOf<StepPlan?>()
            checkAll(500, Arb.long()) { seed ->
                val rnd = Random(seed)
                val phone = OpenPhone("A", "B", "C")
                repeat(30) {
                    when (rnd.nextInt(6)) {
                        0, 1 -> phone.random(ME, rnd)
                        2, 3 -> phone.random(ANNA, rnd)
                        else -> plans += phone.tap(redo = rnd.nextInt(3) == 0)
                    }
                    phone.deliver(rnd.nextInt(4))
                }
            }
            plans.count { it is StepPlan.Write } shouldBeGreaterThan 1000
            plans.count { it == StepPlan.ChangedSince } shouldBeGreaterThan 100
        }

        test("undoing all gives back the items she left alone, and redoing all the last state") {
            checkAll(500, Arb.long()) { seed ->
                val rnd = Random(seed)
                val phone = OpenPhone("A", "B", "C")
                val first = phone.state()
                repeat(12) {
                    phone.deliver() // my phone reads its copy before each write of mine, after the snapshots before it
                    phone.random(if (rnd.nextInt(3) == 0) ANNA else ME, rnd)
                }
                val last = phone.state()
                while (phone.tap() != null) Unit
                val alone = first.filterKeys { id -> phone.hers.none { it.key.first == id } }
                phone.state().filterKeys { it in alone } shouldBe alone
                while (phone.tap(redo = true) != null) Unit
                phone.state() shouldBe last
            }
        }
    })
