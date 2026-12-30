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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import java.time.Instant
import kotlin.random.Random

// trace: M3-04.1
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
    val denied = mutableSetOf<String>()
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
                is HistoryChange.Move -> error("not here")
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

    /** A write of mine that the server denies: my copy shows it, and is without it again. */
    fun denied(
        id: String,
        change: HistoryChange,
    ): String {
        val before = items.toMap()
        val entry = history.note(id, items[id], change)
        write(ME, id, change)
        queue += { history.settled(entry) }
        items.clear()
        items += before
        queue += { history.seen { ids -> before.values.filter { it.id in ids } } }
        queue += { history.denied(entry) }
        denied += id
        return entry
    }

    /** I tick [id] and rename it, but her same tick came first: mine is denied, and no snapshot shows that. */
    fun deniedUnseen(id: String) {
        val now = items.getValue(id)
        val tick = history.note(id, now, SetHave(!now.have))
        write(ME, id, SetHave(!now.have))
        queue += { history.settled(tick) }
        hers[id to null] = clock
        mine(id, rename(now.values.fields, now.name + "x"))
        queue += { history.denied(tick) }
        denied += id
    }

    fun anna(
        id: String,
        change: HistoryChange,
    ) {
        write(ANNA, id, change)
        written(change).forEach { hers[id to it] = clock }
    }

    /** Milk, which I ticked, settled and seen. */
    fun ticked(): ListItem {
        mine(MILK, SetHave(true))
        deliver()
        return items.getValue(MILK)
    }

    /** Snapshots of Milk, null: without it. */
    fun seen(vararg milk: ListItem?) = milk.forEach { now -> history.seen { listOfNotNull(now) } }

    /** Anna removes Milk and I add it again, ticked or not, before my phone shows that it was gone. */
    fun removedAndAddedAgain(have: Boolean) {
        anna(MILK, Remove(items.getValue(MILK).values, mine = true))
        mine(MILK, Add(ItemValues(ItemFields(MILK), have, null)))
    }

    /** One tap on Undo or Redo, which the phone answers after what is queued; null: the button is off. */
    fun tap(redo: Boolean = false): StepPlan? {
        deliver()
        val step = history.stacks().next(redo) ?: return null
        val id = step.last.itemId
        val plan = history.plan(step, items[id], items[id]?.createdAt, items.size)
        val since = { slot: ItemField? -> (hers[id to slot] ?: 0) > wrote.getValue(step.last.id) }
        if (plan is StepPlan.Write) {
            withClue("$plan of $step over her") { written(plan.change).none(since) shouldBe true }
            mine(id, plan.change, step.id.takeIf { !redo }, step.id.takeIf { redo })
        } else {
            val left = (ItemField.entries + null).none(since) && id !in denied // OpenHistory.denied
            withClue("$plan of $step, an item she left alone") { left shouldBe false }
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
        if (who == ANNA) return anna(id, change)
        when (rnd.nextInt(6)) {
            0 -> denied(id, change)
            1 -> if (now == null) mine(id, change) else deniedUnseen(id)
            else -> mine(id, change)
        }
    }
}

private fun rename(
    from: String,
    to: String,
) = rename(ItemFields(from), to)

private fun rename(
    from: ItemFields,
    to: String,
) = Edit(from, from.copy(name = to))

@OptIn(ExperimentalCoroutinesApi::class)
class OpenHistoryTest :
    FunSpec({
        // trace: M3-04.2.1 ITEM-07.3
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

        // trace: M3-04.2.1 ITEM-06.3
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

        // trace: M3-04.1 ITEM-06.3
        // trace: M3-04.2 ITEM-06.3
        // S1-01 of #1420: we both ticked Milk, mine is denied, and my copy then shows nothing but my rename.
        test("a denied tick is no step, and no Undo takes off her tick, also not one of an older tick of mine") {
            val phone = OpenPhone()
            phone.deniedUnseen(MILK)
            phone.tap().shouldBeInstanceOf<StepPlan.Write>()
            phone.tap() shouldBe null
            phone.items.getValue(MILK).let { it.name to it.have } shouldBe (MILK to true)

            val second = OpenPhone()
            second.mine(MILK, SetHave(true))
            second.mine(MILK, SetHave(false))
            second.deniedUnseen(MILK)
            second.tap().shouldBeInstanceOf<StepPlan.Write>()
            listOf(second.tap(), second.tap()) shouldBe List(2) { StepPlan.ChangedSince }
            second.tap() shouldBe null
            second.items.getValue(MILK).have shouldBe true
        }

        // trace: M3-04.2
        test("a denied Undo gives its step back, which then counts as changed since") {
            val phone = OpenPhone()
            val milk = phone.items.getValue(MILK).values
            phone.mine(MILK, Remove(milk, mine = false))
            phone.deliver()
            val step = phone.undo().single()
            phone.history.name(MILK) shouldBe MILK // for the message, though it is gone
            val undo = phone.history.note(MILK, null, Add(milk), undoes = step.id)
            phone.undo() shouldBe emptyList()
            phone.history.settled(undo)
            phone.history.seen { emptyList() }
            phone.history.denied(undo)
            phone.undo() shouldBe listOf(step)
            phone.history.removal(MILK) shouldBe step // so its snackbar's Undo still brings the item back
            phone.history.plan(step, null, null, 0) shouldBe StepPlan.ChangedSince
        }

        // trace: M3-04.2
        test("a denied write sent again is a step again, which others changed in what it wrote only") {
            val phone = OpenPhone()
            phone.mine(MILK, rename(MILK, OAT))
            phone.mine(MILK, SetHave(true))
            phone.deliver()
            val (named, ticked) = phone.undo()
            phone.history.denied(ticked.id)
            phone.undo() shouldBe listOf(named)
            phone.history.resent(ticked.id)
            phone.undo() shouldBe listOf(named, ticked)
            phone.items[MILK] = phone.items.getValue(MILK).copy(have = true)
            val plans = listOf(ticked, named).map { phone.history.plan(it, phone.items[MILK], null, 1) }
            plans.map { it is StepPlan.Write } shouldBe listOf(false, true)
            val gone = OpenPhone()
            gone.mine(MILK, Remove(gone.items.getValue(MILK).values, mine = false))
            gone.deliver()
            val removed = gone.undo().single()
            gone.history.denied(removed.id)
            gone.history.resent(removed.id)
            gone.history.plan(removed, null, null, 0) shouldBe StepPlan.ChangedSince
        }

        // trace: M3-04.1 ITEM-06.4 ITEM-07.4
        test("the buttons, the next step, the item's last name and whether a write waits follow each change") {
            val phone = OpenPhone()
            val history = phone.history
            val now = { listOf(history.offered.value.undo, history.offered.value.redo, history.quiet.value) }
            now() shouldBe listOf(false, false, true)
            phone.mine(MILK, rename(MILK, OAT))
            now() shouldBe listOf(true, false, false)
            phone.deliver()
            now() shouldBe listOf(true, false, true)
            history.name(MILK) shouldBe OAT
            history.stacks().next(redo = false) shouldBe phone.undo().single()
            history.stacks().next(redo = true) shouldBe null
            phone.tap()
            now() shouldBe listOf(false, true, false)
            phone.deliver()
            history.stacks().run { next(redo = true) shouldBe redo.single() }
            phone.anna(MILK, rename(MILK, "Rye"))
            phone.anna(MILK, Remove(phone.items.getValue(MILK).values, mine = true))
            phone.tap(redo = true) shouldBe StepPlan.ChangedSince
            now() shouldBe listOf(false, false, true)
            history.name(MILK) shouldBe "Rye"
            val denied = history.note(MILK, null, SetHave(true))
            now().first() shouldBe true
            history.denied(denied)
            now().first() shouldBe false
            history.resent(denied)
            now().first() shouldBe true
        }

        test("quiet once every write is settled, and at that moment the next step can be planned") {
            runTest {
                val phone = OpenPhone(MILK, "Bread")
                val (milk, bread) = phone.items.values.toList()
                val ids = listOf(milk, bread).map { phone.history.note(it.id, it, SetHave(true)) }
                var plan: StepPlan? = null
                // Resumed in place, as on Main.immediate.
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    phone.history.quiet.first { it }
                    plan = phone.history.plan(phone.undo().last(), bread.copy(have = true, updatedBy = ME), null, 2)
                }
                phone.history.settled(ids.first())
                phone.history.quiet.value shouldBe false
                phone.history.settled(ids.last())
                plan.shouldBeInstanceOf<StepPlan.Write>()
            }
        }

        // trace: M3-04.2
        test("a denied write leaves alone a newer step of mine, and an older one of another field") {
            val milk = OpenPhone().items.getValue(MILK).copy(updatedBy = ME)
            val left = { changes: List<HistoryChange>, denied: Int, now: ListItem ->
                val history = OpenHistory(ME)
                val ids = changes.map { history.note(MILK, milk, it) }
                ids.forEach(history::settled)
                history.denied(ids[denied])
                history.plan(history.stacks().undo.last(), now, null, 1)
            }
            left(listOf(SetHave(true), SetHave(false)), 0, milk).shouldBeInstanceOf<StepPlan.Write>()
            val ticked = milk.copy(have = true)
            left(listOf(SetHave(true), rename(MILK, OAT)), 1, ticked).shouldBeInstanceOf<StepPlan.Write>()
            val fields = ItemFields(MILK)
            val year = Edit(fields, fields.copy(releaseYear = 2001))
            val dated = milk.copy(releaseYear = 2001)
            left(listOf(year, rename(MILK, OAT)), 1, dated).shouldBeInstanceOf<StepPlan.Write>()
        }

        // trace: M3-04.1 ITEM-03.1
        // trace: M3-04.2 ITEM-03.1
        test("the snackbar's removal is of its own item, none that an Undo made, and open again after a Redo") {
            val phone = OpenPhone(MILK, "Bread")
            phone.mine("new", Add(ItemValues(ItemFields("Rye"), false, null)))
            phone.tap()
            phone.history.removal("new") shouldBe null
            listOf(MILK, "Bread").forEach { phone.mine(it, Remove(phone.items.getValue(it).values, mine = false)) }
            phone.history.removal(MILK) shouldBe phone.undo().first()
            phone.tap()
            phone.tap(redo = true)
            phone.history.removal("Bread") shouldBe phone.undo().last()
        }

        // trace: M3-04.1 ITEM-03.1
        // trace: M3-04.2 ITEM-03.1
        test("the snackbar's removal is my last one of the item, and tells when an Undo took it back") {
            val phone = OpenPhone()
            val milk = phone.items.getValue(MILK).values
            val removal = { phone.history.removal(MILK) }
            phone.mine(MILK, SetHave(true))
            removal() shouldBe null
            phone.mine(MILK, Remove(milk.copy(have = true), mine = false))
            val step = phone.undo().last()
            removal() shouldBe step
            phone.tap()
            removal()?.run { id to last.undoes } shouldBe (step.id to step.id)
            phone.mine(MILK, SetHave(false)) // ends the redo, but it is still taken back
            removal()?.last?.undoes shouldBe step.id
            phone.history.denied(phone.history.note(MILK, null, Remove(milk, mine = false)))
            removal() shouldBe null // refused: not the one before, which is taken back already
            phone.mine(MILK, Remove(milk, mine = false))
            phone.anna(MILK, Add(milk))
            phone.tap() shouldBe StepPlan.ChangedSince
            removal()?.last?.undoes shouldBe null // dropped, but the snackbar's Undo still takes it back
            (removal()!!.id > step.id) shouldBe true
        }

        test("each open list has one history of the signed-in user, till it is closed or they sign out") {
            runTest {
                val all = OpenHistories()
                val seen = mutableListOf<StepsOffered>()
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { all.offered("l1").toList(seen) }
                all.of(ME, "l1") shouldBe null
                val first = all.begin(ME, "l1")
                all.begin(ME, "l1") shouldBe first // the screen reads the list again
                first.note(MILK, null, SetHave(true))
                val second = all.begin(ME, "l2").apply { note(MILK, null, SetHave(true)) }
                listOf(all.of(ANNA, "l1"), all.of(null, "l1")) shouldBe listOf(null, null)
                all.end("l1")
                listOf("l1", "l2").map { all.of(ME, it) } shouldBe listOf(null, second)
                all.begin(ME, "l1").note(MILK, null, SetHave(true))
                all.begin(ANNA, "l1") // another user, whom my steps are not offered
                all.of(ME, "l1") shouldBe null
                all.clear()
                listOf("l1", "l2").map { all.of(ANNA, it) ?: all.of(ME, it) } shouldBe listOf(null, null)
                seen.map { it.undo } shouldBe listOf(false, true, false, true, false)
            }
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

        // trace: M3-04.1.1 ITEM-06.3
        // Random(-5214685618231853231) of the random test: the snapshot without the item waits with my removal.
        test("a tick from before her removal stays, though I added the item again and removed it before I saw that") {
            val phone = OpenPhone()
            phone.mine(MILK, SetHave(true))
            phone.deliver()
            phone.removedAndAddedAgain(have = true)
            phone.anna(MILK, rename(MILK, OAT))
            phone.mine(MILK, Remove(phone.items.getValue(MILK).values, mine = true))
            phone.tap().shouldBeInstanceOf<StepPlan.Write>()
            listOf(phone.tap(), phone.tap()) shouldBe List(2) { StepPlan.ChangedSince }
            phone.items.getValue(MILK).let { it.name to it.have } shouldBe (OAT to true)
        }

        // trace: M3-04.1.1 ITEM-06.3
        // Random(-1169922139683565770), the same cause: here she renames it only once it is back.
        test("an untick from before her removal stays, also when she changes the item only after my Undo") {
            val phone = OpenPhone()
            phone.anna(MILK, SetHave(true))
            phone.mine(MILK, SetHave(false))
            phone.deliver()
            phone.removedAndAddedAgain(have = false)
            phone.mine(MILK, SetHave(true))
            phone.mine(MILK, Remove(phone.items.getValue(MILK).values, mine = true))
            phone.tap().shouldBeInstanceOf<StepPlan.Write>()
            phone.anna(MILK, rename(MILK, OAT))
            phone.tap().shouldBeInstanceOf<StepPlan.Write>() // my tick of the item I added
            listOf(phone.tap(), phone.tap()) shouldBe List(2) { StepPlan.ChangedSince }
            phone.items.getValue(MILK).let { it.name to it.have } shouldBe (OAT to false)
        }

        // trace: M3-04.1.1 ITEM-06.3
        test("a tick from before her removal stays, also when I removed the item I added and added it once more") {
            val phone = OpenPhone()
            phone.mine(MILK, SetHave(true))
            phone.deliver()
            phone.removedAndAddedAgain(have = true)
            val added = phone.items.getValue(MILK).values
            phone.mine(MILK, Remove(added, mine = true))
            phone.mine(MILK, Add(added))
            phone.anna(MILK, rename(MILK, OAT))
            List(4) { phone.tap() } shouldBe List(4) { StepPlan.ChangedSince } // the last one: the old tick
            phone.items.getValue(MILK).have shouldBe true
        }

        // trace: M3-04.1.1 ITEM-06.3
        test("my own removal and add, not seen yet, leave my older tick a step") {
            val phone = OpenPhone()
            phone.mine(MILK, SetHave(true))
            phone.deliver()
            val milk = phone.items.getValue(MILK).values
            phone.mine(MILK, Remove(milk, mine = false))
            phone.mine(MILK, Add(milk))
            repeat(3) { phone.tap().shouldBeInstanceOf<StepPlan.Write>() }
            phone.items.getValue(MILK).have shouldBe false
        }

        // trace: M3-04.1.1 ITEM-06.3
        test("a tick from before a removal stays, also when my other phone put the item back before I removed it") {
            val phone = OpenPhone()
            val history = phone.history
            phone.mine(MILK, SetHave(true))
            phone.deliver()
            val ticked = phone.items.getValue(MILK)
            val removal = history.note(MILK, ticked, Remove(ticked.values, mine = false))
            listOf(null, ticked.copy(updatedAt = time(9)), null).forEach { now -> history.seen { listOfNotNull(now) } }
            history.settled(removal)
            val (tick, removed) = phone.undo()
            val back = history.plan(removed, null, null, 0).shouldBeInstanceOf<StepPlan.Write>()
            history.settled(history.note(MILK, null, back.change, undoes = removed.id))
            history.plan(tick, ticked, null, 1) shouldBe StepPlan.ChangedSince
        }

        // trace: M3-04.1.1 ITEM-06.3
        test("a tick from before a removal stays, also when a rename of mine waited too when that removal was seen") {
            val phone = OpenPhone()
            val ticked = phone.ticked()
            val changes = listOf(rename(MILK, OAT), Remove(ticked.values, mine = false))
            val (named, removal) = changes.map { phone.history.note(MILK, ticked, it) }
            phone.seen(null)
            phone.history.settled(named)
            phone.seen(ticked, null) // back by my other phone, then my removal
            phone.history.settled(removal)
            phone.history.settled(phone.history.note(MILK, null, Add(ticked.values), undoes = removal))
            phone.history.plan(phone.undo().first(), ticked, null, 1) shouldBe StepPlan.ChangedSince
        }

        // trace: M3-04.1.1 ITEM-06.3
        test("a denied add sent again counts as changed since, also when the denial came before it was settled") {
            val phone = OpenPhone()
            phone.mine(MILK, SetHave(true))
            phone.deliver()
            val milk = phone.items.getValue(MILK)
            val add = phone.history.note(MILK, null, Add(milk.values))
            phone.history.denied(add)
            phone.seen(null) // her removal from before it
            phone.history.settled(add)
            phone.history.resent(add)
            phone.history.plan(phone.undo().last(), milk, null, 1) shouldBe StepPlan.ChangedSince
        }

        // trace: M3-04.1.1 ITEM-06.3
        // R1-01 of #1514. Back by my other phone, or by her below a write of mine that is not confirmed yet.
        test("a tick from before a removal stays, also when I removed the item that came back and added it again") {
            val phone = OpenPhone()
            val history = phone.history
            val ticked = phone.ticked()
            val removal = history.note(MILK, ticked, Remove(ticked.values, mine = false))
            val add = history.note(MILK, null, Add(ticked.values))
            phone.seen(null, ticked, null)
            history.settled(removal)
            phone.seen(ticked)
            history.settled(add)
            phone.undo().map { history.plan(it, ticked, null, 1) }.first() shouldBe StepPlan.ChangedSince
        }

        // trace: M3-04.1.1 ITEM-06.3
        test("an item that went and came back twice before my removal: what I did after that is still a step") {
            val phone = OpenPhone()
            val history = phone.history
            val ticked = phone.ticked()
            val remove = Remove(ticked.values, mine = false)
            val ids = listOf(remove, Add(ticked.values), remove).map { history.note(MILK, ticked, it) }
            phone.seen(null, ticked, null, ticked)
            listOf(null, ticked, null).zip(ids).forEach { (now, id) ->
                phone.seen(now)
                history.settled(id)
            }
            for (now in listOf(null, ticked, null)) {
                val step = phone.undo().last()
                val undo = history.plan(step, now, null, 0).shouldBeInstanceOf<StepPlan.Write>()
                history.settled(history.note(MILK, now, undo.change, undoes = step.id))
            }
            history.plan(phone.undo().single(), ticked, null, 1) shouldBe StepPlan.ChangedSince
        }

        // trace: M3-04.1.1 ITEM-06.3
        // S1-01 of #1514: nobody else wrote.
        test("my add of an item I removed is a step, also when no snapshot came between its answer and my next tick") {
            val phone = OpenPhone()
            val history = phone.history
            val milk = phone.items.getValue(MILK).copy(updatedBy = ME)
            val changes = listOf(Remove(milk.values, mine = false), Add(milk.values), SetHave(true))
            val (removal, add, tick) = changes.map { history.note(MILK, milk, it) }
            phone.seen(null)
            history.settled(removal)
            history.settled(add)
            phone.seen(milk.copy(have = true))
            history.settled(tick)
            history.plan(phone.undo().last(), milk.copy(have = true), null, 1).shouldBeInstanceOf<StepPlan.Write>()
            history.settled(history.note(MILK, milk, SetHave(false), undoes = tick))
            history.plan(phone.undo().last(), milk, null, 1).shouldBeInstanceOf<StepPlan.Write>()
        }

        // trace: M3-04.1.1 ITEM-06.3
        // S1-02 of #1514, (a) and (b), and a snapshot of another item's change between.
        test("my older step stays when the snapshots of two waiting writes of mine come before the first is settled") {
            val phone = OpenPhone()
            val ticked = phone.ticked()
            val both = { first: HistoryChange, second: HistoryChange, seen: List<ListItem?> ->
                val ids = listOf(first, second).map { phone.history.note(MILK, ticked, it) }
                phone.seen(*seen.toTypedArray())
                ids.forEach {
                    phone.history.settled(it)
                    phone.seen(ticked) // again, with a change of another item
                }
                phone.history.plan(phone.undo().first(), ticked, null, 1).shouldBeInstanceOf<StepPlan.Write>()
            }
            both(Remove(ticked.values, mine = false), Add(ticked.values), listOf(null, null, ticked, ticked))
            both(SetHave(false), SetHave(true), listOf(ticked.copy(have = false), ticked))
        }

        // trace: M3-04.1.1 ITEM-06.3
        test("my older steps stay when I remove an item once more and a snapshot from before that comes late") {
            val phone = OpenPhone()
            val ticked = phone.ticked()
            val remove = Remove(ticked.values, mine = false)
            phone.mine(MILK, remove)
            phone.mine(MILK, Add(ticked.values))
            phone.deliver()
            phone.mine(MILK, remove)
            phone.seen(ticked)
            repeat(4) { phone.tap().shouldBeInstanceOf<StepPlan.Write>() }
        }

        // trace: M3-04.1.1 ITEM-06.3
        test("my add of an item that she removed is still a step when I removed and added it once more") {
            val phone = OpenPhone()
            phone.ticked()
            phone.removedAndAddedAgain(have = true)
            val removal = Remove(phone.items.getValue(MILK).values, mine = true)
            phone.mine(MILK, removal)
            phone.deliver(1) // her removal, with mine waiting
            phone.mine(MILK, Add(removal.item))
            repeat(3) { phone.tap().shouldBeInstanceOf<StepPlan.Write>() }
            phone.tap() shouldBe StepPlan.ChangedSince
        }

        // trace: M3-04.1.1 ITEM-06.3
        test("a tick from before her removal stays when no snapshot showed that removal, only my add") {
            val phone = OpenPhone()
            val ticked = phone.ticked()
            val add = phone.history.note(MILK, null, Add(ticked.values))
            phone.seen(ticked)
            phone.history.settled(add)
            val hers = ticked.copy(name = OAT, updatedAt = time(9), updatedBy = ANNA)
            phone.undo().map { phone.history.plan(it, hers, null, 1) } shouldBe List(2) { StepPlan.ChangedSince }
        }

        // trace: M3-04.1.1 ITEM-06.3
        test("my add of an item I removed is a step, also when no snapshot showed the add at all") {
            val phone = OpenPhone()
            val ticked = phone.ticked()
            val changes = listOf(Remove(ticked.values, mine = false), Add(ticked.values))
            val ids = changes.map { phone.history.note(MILK, ticked, it) }
            phone.seen(null)
            ids.forEach(phone.history::settled)
            phone.history.plan(phone.undo().last(), ticked, null, 1).shouldBeInstanceOf<StepPlan.Write>()
        }

        // trace: M3-04.1.1 ITEM-06.3
        // R1-02 of #1514
        test("my add of an item that she removed unseen is still a step, the tick from before it is not") {
            val phone = OpenPhone()
            phone.mine(MILK, SetHave(true))
            phone.deliver()
            phone.removedAndAddedAgain(have = true)
            phone.mine(MILK, Remove(phone.items.getValue(MILK).values, mine = true))
            repeat(2) { phone.tap().shouldBeInstanceOf<StepPlan.Write>() } // my removal, then my add
            phone.tap() shouldBe StepPlan.ChangedSince
        }

        // trace: M3-04.1.1 ITEM-06.3
        // R2-01 and S2-01 of #1514: added again without the tick, and with it.
        for (have in listOf(false, true)) {
            test("my tick after her removal and add is a step when I removed and added it again, ticked: $have") {
                val phone = OpenPhone()
                val milk = phone.items.getValue(MILK).values
                phone.anna(MILK, Remove(milk, mine = true))
                phone.anna(MILK, Add(milk))
                phone.mine(MILK, SetHave(true))
                phone.mine(MILK, Remove(milk.copy(have = true), mine = false))
                phone.mine(MILK, Add(milk.copy(have = have)))
                repeat(3) { phone.tap().shouldBeInstanceOf<StepPlan.Write>() }
            }
        }

        // trace: M3-04.1.1 ITEM-06.3
        // S2-01 of #1514, a shorter order
        test("my tick after her removal and add is a step when I removed it and the tick was answered early") {
            val phone = OpenPhone()
            val milk = phone.items.getValue(MILK)
            val ticked = milk.copy(have = true, updatedAt = time(3), updatedBy = ME)
            val changes = listOf(SetHave(true), Remove(ticked.values, mine = false))
            val (tick, removal) = changes.map { phone.history.note(MILK, milk, it) }
            phone.seen(null, milk.copy(updatedAt = time(2)))
            phone.history.settled(tick)
            phone.seen(ticked, null)
            phone.history.settled(removal)
            phone.history.settled(phone.history.note(MILK, null, Add(ticked.values), undoes = removal))
            phone.history.plan(phone.undo().first(), ticked, null, 1).shouldBeInstanceOf<StepPlan.Write>()
        }

        // trace: M3-04.1.1 ITEM-06.3
        // R2-01 of #1514: the item came back below a write of mine, so only the change of hers tells that it was gone.
        test("a tick from before a removal stays, also when she changed the item that came back before I removed it") {
            val phone = OpenPhone()
            val ticked = phone.ticked()
            val hers = ticked.copy(name = OAT, updatedAt = time(9), updatedBy = ANNA)
            val changes = listOf(Remove(hers.values, mine = false), Add(hers.values))
            val (removal, add) = changes.map { phone.history.note(MILK, hers, it) }
            phone.seen(null, ticked, hers, null)
            phone.history.settled(removal)
            val mine = hers.copy(updatedAt = time(10), updatedBy = ME)
            phone.seen(mine)
            phone.history.settled(add)
            phone.history.plan(phone.undo().first(), mine, null, 1) shouldBe StepPlan.ChangedSince
        }
    })

/** Apart, so that PIT runs the quick tests above on a mutant without these random histories (#1770). */
class OpenHistoryRandomTest :
    FunSpec({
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
                untilOff { phone.tap() }
                val alone = first.filterKeys { id -> id !in phone.denied && phone.hers.none { it.key.first == id } }
                phone.state().filterKeys { it in alone } shouldBe alone
                untilOff { phone.tap(redo = true) }
                phone.state() shouldBe last
            }
        }
    })
