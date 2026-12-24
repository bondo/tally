package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.HistoryChange.Add
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Edit
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Remove
import dk.bjarkebjarke.tally.domain.list.HistoryChange.SetHave
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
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

private val ListItem.fields get() = ItemFields(name, releaseYear, reReleaseYear)

private val ListItem.values get() = ItemValues(fields, have, createdAt)

/**
 * An open list on my phone: [items] is its copy, and each write of it queues what the phone's main thread gets, in
 * order: the snapshot and, for a write of mine, that it is settled. [hers]: when Anna last wrote what, by the clock.
 */
private class Phone(
    vararg names: String = arrayOf(MILK),
) {
    val history = OpenHistory(ME)
    val items = names.associateWith { ListItem(it, it, false, null, null, ANNA, time(0), time(0), ANNA) }.toMutableMap()
    val hers = mutableMapOf<Pair<String, ItemField?>, Int>()
    val wrote = mutableMapOf<String, Int>()
    private val queue = ArrayDeque<() -> Unit>()
    private var clock = 0

    fun state() = items.mapValues { it.value.values }

    /** The next [n] things in the queue reach the history. */
    fun deliver(n: Int = queue.size) = repeat(minOf(n, queue.size)) { queue.removeFirst()() }

    private fun write(
        who: String,
        id: String,
        change: HistoryChange,
    ) {
        val at = time(++clock)
        val now = items[id]
        when (change) {
            is Remove -> {
                items -= id
            }

            is Add -> {
                val (name, release, reRelease) = change.item.fields
                val created = change.item.createdAt ?: at
                items[id] = ListItem(id, name, change.item.have, release, reRelease, who, created, at, who)
            }

            is Edit -> {
                val (name, release, reRelease) = now!!.fields.with(change.fields, change.after)
                items[id] = now.copy(name = name, releaseYear = release, reReleaseYear = reRelease)
            }

            is SetHave -> {
                items[id] = now!!.copy(have = change.have)
            }
        }
        items[id]?.let { items[id] = it.copy(updatedAt = at, updatedBy = who) }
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
        val all = ItemField.entries + null
        val slots =
            if (change is Edit) {
                change.fields
            } else if (change is SetHave) {
                listOf(null)
            } else {
                all
            }
        slots.forEach { hers[id to it] = clock }
    }

    /** One tap on Undo or Redo, which the phone answers after what is queued; null: the button is off. */
    fun tap(redo: Boolean = false): StepPlan? {
        deliver()
        val stacks = history.stacks()
        val step = (if (redo) stacks.redo else stacks.undo).lastOrNull() ?: return null
        val id = step.last.itemId
        val plan = history.plan(step, items[id], items[id]?.createdAt, items.size)
        if (plan is StepPlan.Write) {
            val slots =
                when (val change = plan.change) {
                    is Edit -> change.fields
                    is SetHave -> setOf(null)
                    else -> ItemField.entries + null
                }
            val since = slots.filter { (hers[id to it] ?: 0) > wrote.getValue(step.last.id) }
            withClue("$plan of $step over her") { since.shouldBeEmpty() }
            mine(id, plan.change, step.id.takeIf { !redo }, step.id.takeIf { redo })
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
                else -> Edit(now.fields, values.fields).takeIf { it.fields.isNotEmpty() } ?: return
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
            val phone = Phone()
            val states = mutableListOf(phone.state())
            phone.tap().shouldBeNull()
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
            phone.tap().shouldBeNull()
            states.drop(1).forEach {
                phone.tap(redo = true).shouldBeInstanceOf<StepPlan.Write>()
                phone.state() shouldBe it // the item I added has its own createdAt again
            }
            phone.tap(redo = true).shouldBeNull()
        }

        // M3.md H4 (a) and (b)
        test("her tick stays when my rename goes back, also when she ticked as I had") {
            val phone = Phone()
            phone.mine(MILK, rename(MILK, OAT))
            phone.anna(MILK, SetHave(true))
            phone.tap().shouldBeInstanceOf<StepPlan.Write>()
            phone.items.getValue(MILK).let { it.name to it.have } shouldBe (MILK to true)

            val second = Phone()
            second.mine(MILK, SetHave(true))
            second.anna(MILK, SetHave(false))
            second.anna(MILK, SetHave(true))
            second.deliver()
            second.mine(MILK, rename(MILK, OAT))
            second.tap().shouldBeInstanceOf<StepPlan.Write>()
            second.tap() shouldBe StepPlan.ChangedSince
            second.items.getValue(MILK).let { it.name to it.have } shouldBe (MILK to true)
            second.tap().shouldBeNull() // dropped
        }

        test("only the time of her write moved: the whole item counts as changed") {
            val phone = Phone()
            phone.mine(MILK, rename(MILK, OAT))
            phone.deliver()
            val item = phone.items.getValue(MILK)
            val step =
                phone.history
                    .stacks()
                    .undo
                    .single()
            val plan = { now: ListItem -> phone.history.plan(step, now, null, 1) }
            // The same item again, or a write of mine: nothing of others.
            plan(item).shouldBeInstanceOf<StepPlan.Write>()
            plan(item.copy(updatedAt = time(8))).shouldBeInstanceOf<StepPlan.Write>()
            // Her uid taken off the item when she left does not move the time (M2.md L6).
            plan(item.copy(updatedAt = time(8), updatedBy = null)).shouldBeInstanceOf<StepPlan.Write>()
            plan(item.copy(updatedAt = time(9), updatedBy = ANNA)) shouldBe StepPlan.ChangedSince
            phone.history
                .stacks()
                .undo
                .shouldBeEmpty()
        }

        test("a snapshot from before my write does not count as someone else's change") {
            val phone = Phone()
            val before = phone.items.getValue(MILK)
            val first = phone.history.note(MILK, before, rename(MILK, OAT))
            phone.history.seen { listOf(before.copy(updatedBy = ME)) } // late: an earlier write of mine
            val mine = before.copy(name = OAT, updatedAt = time(5), updatedBy = ME)
            val second = phone.history.note(MILK, mine, SetHave(true))
            phone.history.seen { listOf(mine) }
            phone.history.settled(first)
            phone.history.seen { listOf(mine.copy(have = true)) }
            phone.history.settled(second)
            val steps = phone.history.stacks().undo
            steps shouldHaveSize 2
            steps.forEach {
                phone.history.plan(it, mine.copy(have = true), null, 1).shouldBeInstanceOf<StepPlan.Write>()
            }
        }

        test("a write made while no snapshots come is still mine when they come again") {
            val phone = Phone()
            val before = phone.items.getValue(MILK)
            phone.history.settled(phone.history.note(MILK, before, rename(MILK, OAT)))
            val mine = before.copy(name = OAT, updatedAt = time(5), updatedBy = ME)
            phone.history.seen { listOf(mine) }
            val step =
                phone.history
                    .stacks()
                    .undo
                    .single()
            phone.history.plan(step, mine, null, 1).shouldBeInstanceOf<StepPlan.Write>()
        }

        test("only the items I changed are read from a snapshot") {
            val phone = Phone(MILK, "Bread")
            var asked = emptySet<String>()
            val read = { ids: Set<String> -> emptyList<ListItem>().also { asked = ids } }
            phone.history.seen(read)
            asked.shouldBeEmpty()
            phone.mine("Bread", SetHave(true))
            phone.history.seen(read)
            asked shouldBe setOf("Bread")
        }

        test("an item she removed and put back is not mine to change, nor does mine come back over hers") {
            val phone = Phone(MILK, "Bread")
            val milk = phone.items.getValue(MILK).values
            phone.mine(MILK, SetHave(true))
            phone.anna(MILK, Remove(milk, mine = true))
            phone.deliver()
            phone.anna(MILK, Add(milk.copy(have = true)))
            phone.tap() shouldBe StepPlan.ChangedSince
            phone.mine("Bread", Remove(phone.items.getValue("Bread").values, mine = false))
            phone.anna("Bread", Add(milk))
            phone.anna("Bread", Remove(milk, mine = true))
            phone.tap() shouldBe StepPlan.ChangedSince
            phone.items.keys shouldBe setOf(MILK)
        }

        // trace: M3-04 ITEM-06.7 ITEM-06.8
        test("on a full list a removal stays on the stack until there is room") {
            val phone = Phone()
            val milk = phone.items.getValue(MILK).values
            phone.mine(MILK, Remove(milk, mine = true))
            phone.deliver()
            val step =
                phone.history
                    .stacks()
                    .undo
                    .single()
            phone.history.plan(step, null, null, CountedWrites.MAX_ITEMS) shouldBe StepPlan.ListFull
            val back = phone.history.plan(step, null, null, 0).shouldBeInstanceOf<StepPlan.Write>()
            back.change to back.createdBy shouldBe (Add(milk) to ME)
        }

        test("a new change of mine ends my redo, one of hers does not") {
            val phone = Phone(MILK, "Bread")
            phone.mine(MILK, SetHave(true))
            phone.tap()
            phone.anna("Bread", SetHave(true))
            phone.tap(redo = true).shouldBeInstanceOf<StepPlan.Write>()
            phone.tap()
            phone.mine("Bread", rename("Bread", "Rye"))
            phone.tap(redo = true).shouldBeNull()
        }

        // Phone.tap checks each write against the record of hers.
        test("random changes of two people, snapshots late: no step writes what she wrote since") {
            val plans = mutableListOf<StepPlan?>()
            checkAll(500, Arb.long()) { seed ->
                val rnd = Random(seed)
                val phone = Phone("A", "B", "C")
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

        test("undoing all gives back every value she did not write, and redoing all the last state") {
            checkAll(500, Arb.long()) { seed ->
                val rnd = Random(seed)
                val phone = Phone("A", "B", "C")
                val first = phone.state()
                repeat(12) {
                    phone.deliver() // my phone reads its copy before each write of mine, after the snapshots before it
                    phone.random(if (rnd.nextInt(3) == 0) ANNA else ME, rnd)
                }
                val last = phone.state()
                while (phone.tap() != null) Unit
                for ((id, was) in first) {
                    if (ItemField.entries.any { id to it in phone.hers } || id to null in phone.hers) continue
                    phone.items[id]?.values shouldBe was
                }
                while (phone.tap(redo = true) != null) Unit
                phone.state() shouldBe last
            }
        }
    })
