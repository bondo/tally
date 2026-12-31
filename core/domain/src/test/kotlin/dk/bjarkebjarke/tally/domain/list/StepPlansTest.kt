package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.HistoryChange.Add
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Edit
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Remove
import dk.bjarkebjarke.tally.domain.list.HistoryChange.SetHave
import dk.bjarkebjarke.tally.domain.list.OthersSince.Companion.EVERYTHING
import dk.bjarkebjarke.tally.domain.list.OthersSince.Companion.NOTHING
import dk.bjarkebjarke.tally.domain.list.OthersSince.NotKnown
import dk.bjarkebjarke.tally.domain.list.OthersSince.Wrote
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.time.Instant
import kotlin.random.Random

// trace: M3-02.1 ITEM-06.1 ITEM-06.2 ITEM-06.3 ITEM-07.1 ITEM-07.2 ITEM-07.3 ITEM-07.4

private const val ME = "me"
private const val ANNA = "anna"
private const val MILK = "Milk"
private val TO_OAT = Edit(ItemFields(MILK), ItemFields("Oat milk"))

private fun time(n: Int) = Instant.ofEpochMilli(n.toLong())

internal val ListItem.values get() = kept(createdAt)

/** What [change] writes; null: the check. */
internal fun written(change: HistoryChange): Set<ItemField?> =
    when (change) {
        is Edit -> change.fields
        is SetHave -> setOf(null)
        else -> ItemField.entries.toSet() + null
    }

/** The list on the server, my log and Anna's, and [hers], the test's own record of when she last wrote what. */
internal class World(
    vararg names: String = arrayOf(MILK),
) {
    val items = names.associateWith { ListItem(it, it, false, null, null, ANNA, time(0), time(0), ANNA) }.toMutableMap()
    val removed = mutableMapOf<String, ItemValues>()
    val mine = mutableListOf<HistoryEntry>()
    val annas = mutableListOf<HistoryEntry>()
    val hers = mutableMapOf<Pair<String, ItemField?>, Int>()
    val dropped = mutableSetOf<String>()
    var clock = 1

    fun values(id: String) = items.getValue(id).values

    fun state() = items.mapValues { it.value.values }

    fun by(
        who: String,
        id: String,
        change: HistoryChange,
        seen: Int = clock,
        names: (HistoryEntry) -> HistoryEntry = { it },
    ): HistoryEntry {
        val at = time(++clock)
        val next =
            when (change) {
                is Add -> change.item.copy(createdAt = change.item.createdAt ?: at)
                is Remove -> null
                is Edit -> values(id).let { it.copy(fields = it.fields.with(change.fields, change.after)) }
                is SetHave -> values(id).copy(have = change.have)
                is HistoryChange.Move -> error("not here")
            }
        if (next == null) {
            removed[id] = values(id)
            items -= id
        } else {
            val (name, release, reRelease) = next.fields
            val by = if (id in items) items.getValue(id).createdBy else who
            items[id] = ListItem(id, name, next.have, release, reRelease, by, next.createdAt!!, at, who)
        }
        if (who != ME) written(change).forEach { hers[id to it] = clock }
        val entry = names(HistoryEntry("$clock", at, id, change, base = time(seen)))
        return entry.also { (if (who == ME) mine else annas) += it }
    }

    fun stacks() = History.stacks(mine, dropped, mapOf(ANNA to annas))

    /** What she wrote to [id] after [at]. */
    fun since(
        id: String,
        at: Instant?,
    ) = hers.filter { (key, n) -> key.first == id && time(n) > at }.keys.map { it.second }

    /**
     * One tap on Undo or Redo, by her log ([online]; the notes are wrong) or by the notes, by a phone that had [seen]
     * all up to then; null: the button is off.
     */
    fun tap(
        undo: Boolean = true,
        online: Boolean = true,
        seen: Int = clock,
    ): StepPlan? {
        val step = stacks().let { if (undo) it.undo else it.redo }.lastOrNull() ?: return null
        val id = step.last.itemId
        val since = since(id, step.last.at)
        val noted = if (online) EVERYTHING else Wrote(since.filterNotNull().toSet(), null in since)
        val others = StepPlans.othersSince(step, items[id], ME, annas.takeIf { online }, noted)
        val plan = StepPlans.plan(step, items[id], items.size, ME, others)
        if (plan is StepPlan.Write) {
            withClue("$plan of $step, she wrote $since") { written(plan.change).none { it in since } shouldBe true }
            val (size, had) = items.size to items.values.count { it.have }
            by(ME, id, plan.change, seen) {
                it.copy(undoes = step.id.takeIf { undo }, redoes = step.id.takeIf { !undo }, half = step.half)
            }
            if (plan.change is Add) items[id] = items.getValue(id).copy(createdBy = plan.createdBy)
            plan.batch.itemCountDelta shouldBe items.size - size
            plan.batch.haveCountDelta shouldBe items.values.count { it.have } - had
        } else {
            plan shouldBe StepPlan.ChangedSince
            dropped += step.key
        }
        return plan
    }

    fun randomChange(
        who: String,
        rnd: Random,
    ) {
        // Few values, so that people often write the same one.
        val fields =
            ItemFields("AB".random(rnd).toString(), listOf(null, 1979).random(rnd), listOf(null, 1980).random(rnd))
        val back = (removed.keys - items.keys).randomOrNull(rnd).takeIf { who == ANNA }
        val id = items.keys.randomOrNull(rnd)
        val kind = rnd.nextInt(5)
        when {
            kind == 0 && back != null -> by(who, back, Add(removed.getValue(back)))
            kind == 0 || id == null -> by(who, "n$clock", Add(ItemValues(fields, rnd.nextBoolean(), time(clock))))
            kind == 1 -> by(who, id, Remove(values(id), items.getValue(id).createdBy == who))
            kind == 2 || values(id).fields == fields -> by(who, id, SetHave(!values(id).have))
            else -> by(who, id, Edit(values(id).fields, fields))
        }
    }
}

class StepPlansTest :
    FunSpec({
        // M3.md H4, the owner's two examples, with her log answered and with only the phone's notes.
        for (online in listOf(true, false)) {
            test("H4 (a): I rename, Anna ticks, Undo: the old name is back, her tick stays (logs known: $online)") {
                val world = World()
                world.by(ME, MILK, TO_OAT)
                world.by(ANNA, MILK, SetHave(true))
                world.tap(online = online).shouldBeInstanceOf<StepPlan.Write>()
                world.values(MILK) shouldBe ItemValues(ItemFields(MILK), true, time(0))
            }

            test("H4 (b): I tick, Anna unticks and ticks, I rename, Undo twice: her tick stays (logs known: $online)") {
                val world = World()
                world.by(ME, MILK, SetHave(true))
                world.by(ANNA, MILK, SetHave(false))
                world.by(ANNA, MILK, SetHave(true))
                world.by(ME, MILK, TO_OAT)
                world.tap(online = online).shouldBeInstanceOf<StepPlan.Write>()
                world.tap(online = online) shouldBe StepPlan.ChangedSince
                world.values(MILK) shouldBe ItemValues(ItemFields(MILK), true, time(0))
                world.tap(online = online).shouldBeNull()
            }
        }

        test("each kind of change is taken back newest first and put on again in the opposite order") {
            val world = World()
            val new = ItemValues(ItemFields("New", 1979), false, createdAt = null)
            val newer = ItemFields("Newer", null, 2003)
            val states = mutableListOf(world.state())
            listOf(
                "new" to Add(new),
                "new" to SetHave(true),
                "new" to Edit(new.fields, newer),
                "new" to Remove(ItemValues(newer, true, time(2)), mine = true),
                MILK to Remove(world.values(MILK), mine = false),
            ).forEach { (id, change) -> world.by(ME, id, change).also { states += world.state() } }
            val adders = mutableListOf<String?>()
            for (state in states.dropLast(1).reversed()) {
                adders += world.tap().shouldBeInstanceOf<StepPlan.Write>().createdBy
                world.state() shouldBe state
            }
            adders shouldBe listOf(null, ME, null, null, null) // H8: only an item I added names me again
            world.mine.last().change shouldBe Remove(new.copy(createdAt = time(2)), mine = true)
            world.tap().shouldBeNull() // nothing left: the button is off
            for (state in states.drop(1)) {
                world.tap(undo = false).shouldBeInstanceOf<StepPlan.Write>()
                world.state() shouldBe state
            }
            world.tap(undo = false).shouldBeNull()
            // Milk was Anna's, so it is still not mine after it came back and went again (H8).
            world.mine.last().change shouldBe Remove(world.removed.getValue(MILK), mine = false)
        }

        // On a full list too: only an item that comes back is refused there (ITEM-06.8).
        test("only what still has the value I left goes back, also when nothing says who changed it") {
            val left = ItemFields("Oat milk", 1979)
            val now = World().items.getValue(MILK).copy(name = "Oat milk", releaseYear = 1979)
            val other = now.copy(name = "Soy milk")
            val plan = { change: HistoryChange, item: ListItem, others: OthersSince ->
                val step = HistoryStep("a", HistoryEntry("a", time(1), MILK, change))
                StepPlans.plan(step, item, 2000, ME, others).let { (it as? StepPlan.Write)?.batch?.change ?: it }
            }
            val add = Add(ItemValues(left, false, time(0)))
            plan(add, now, NOTHING) shouldBe ItemChange.Delete(MILK)
            listOf(other, now.copy(have = true)).forEach { plan(add, it, NOTHING) shouldBe StepPlan.ChangedSince }
            val edit = Edit(ItemFields(MILK), left)
            plan(edit, other, NOTHING) shouldBe ItemChange.Edit(MILK, setOf(ItemField.ReleaseYear))
            plan(edit, other, NotKnown) shouldBe StepPlan.NotKnown
        }

        test("an edit she changed in part is taken back in part, and Redo puts only that part on again") {
            val world = World(MILK, "Bread")
            world.by(ME, MILK, Edit(ItemFields(MILK), ItemFields("Oat milk", 1979)))
            world.by(ANNA, MILK, Edit(ItemFields("Oat milk", 1979), ItemFields("Oat milk", 1980)))
            val undo = world.tap().shouldBeInstanceOf<StepPlan.Write>()
            undo.batch.change shouldBe ItemChange.Edit(MILK, setOf(ItemField.Name))
            world.values(MILK).fields shouldBe ItemFields(MILK, 1980)
            world.by(ANNA, "Bread", Edit(ItemFields("Bread"), ItemFields("Rye"))) // another item: my Redo stays on
            world.tap(undo = false).shouldBeInstanceOf<StepPlan.Write>()
            world.values(MILK).fields shouldBe ItemFields("Oat milk", 1980)
            world.tap().shouldBeInstanceOf<StepPlan.Write>()
            world.by(ME, "Bread", SetHave(true))
            world.tap(undo = false).shouldBeNull() // a new change of mine turns it off
        }

        test("an add or a removal is left alone when someone touched the item since") {
            val world = World()
            val milk = world.values(MILK)
            world.by(ME, "new", Add(milk))
            world.by(ANNA, "new", SetHave(true))
            world.by(ANNA, "new", SetHave(false))
            world.tap() shouldBe StepPlan.ChangedSince
            world.by(ME, MILK, Remove(milk, mine = false))
            world.by(ANNA, MILK, Add(milk))
            world.tap() shouldBe StepPlan.ChangedSince
            world.by(ME, MILK, Remove(milk, mine = false))
            world.annas -= world.by(ANNA, MILK, Add(milk)) // by an older version: no entry
            world.by(ANNA, MILK, Remove(milk, mine = true))
            world.tap() shouldBe StepPlan.ChangedSince
            world.items.keys shouldBe setOf("new")
        }

        // trace: M3-02.1 ITEM-06.5
        test("not known whether someone wrote since: the step stays, unless the change is seen or cannot be") {
            val world = World()
            val step = world.by(ME, MILK, TO_OAT).let { HistoryStep(it.id, it) }
            val item = world.items.getValue(MILK)
            val later = item.copy(updatedAt = time(9))
            val since = { now: ListItem?, noted: OthersSince -> StepPlans.othersSince(step, now, ME, null, noted) }
            // The item's last write is still mine: nobody wrote since, whatever the notes say.
            listOf(NotKnown, EVERYTHING).forEach { since(item, it) shouldBe NOTHING }
            listOf(later, item.copy(updatedBy = ANNA), null).forEach { since(it, NotKnown) shouldBe NotKnown }
            since(later, Wrote(have = true)) shouldBe Wrote(have = true)
            StepPlans.plan(step, later, 1, ME, StepPlans.othersSince(step, later, ME, null)) shouldBe StepPlan.NotKnown
            // Seen on the phone: another name, or no item.
            StepPlans.plan(step, later.copy(name = "Soy milk"), 1, ME, NotKnown) shouldBe StepPlan.ChangedSince
            StepPlans.plan(step, null, 0, ME, NotKnown) shouldBe StepPlan.ChangedSince
            // Not confirmed yet: nobody can have written after it.
            val pending = step.copy(last = step.last.copy(at = null))
            listOf(null, world.annas).forEach { StepPlans.othersSince(pending, later, ME, it) shouldBe NOTHING }
            StepPlans.othersSince(pending, later, ME, null, EVERYTHING) shouldBe EVERYTHING
            // One write sets an add's `at` and its item's createdAt. The phone's copy may hold only an estimate of it.
            listOf(null to null, null to time(1), time(2) to null).forEach { (at, own) ->
                val add = step.copy(last = step.last.copy(at = at, change = Add(item.values.copy(createdAt = own))))
                val undo = StepPlans.plan(add, item, 1, ME, NOTHING).shouldBeInstanceOf<StepPlan.Write>()
                undo.change shouldBe Remove(item.values.copy(createdAt = own ?: at), mine = false)
            }
        }

        test("a last write by someone else without an entry counts as a change of the whole item") {
            val world = World()
            val step = world.by(ME, MILK, TO_OAT).let { HistoryStep(it.id, it) }
            val tick = world.by(ANNA, MILK, SetHave(true))
            val item = world.items.getValue(MILK)
            val since = { now: ListItem?, logs: List<HistoryEntry> -> StepPlans.othersSince(step, now, ME, logs) }
            since(item, listOf(tick)) shouldBe Wrote(have = true)
            since(item, emptyList()) shouldBe EVERYTHING
            since(item.copy(updatedAt = step.last.at!!), emptyList()) shouldBe EVERYTHING
            since(item, listOf(tick.copy(itemId = "other"))) shouldBe EVERYTHING
            since(item.copy(updatedAt = time(9), updatedBy = null), listOf(tick)) shouldBe EVERYTHING
            // My own last write, no item, or a copy older than the step says nothing about others.
            val mine = item.copy(updatedBy = ME)
            listOf(mine, null, item.copy(updatedAt = time(1))).forEach { since(it, emptyList()) shouldBe NOTHING }
            // Before the step does not count; in the same millisecond it does, to be safe.
            since(mine, listOf(tick.copy(at = time(1)))) shouldBe NOTHING
            since(mine, listOf(tick.copy(at = step.last.at))) shouldBe Wrote(have = true)
        }

        // trace: M3-02.1 ITEM-06.7 ITEM-06.8
        test("a removed item comes back whole, unless the list holds 2,000 items") {
            val values = ItemValues(ItemFields(MILK, 1979, 2003), true, time(0))
            val step = HistoryStep("a", HistoryEntry("a", time(1), MILK, Remove(values, mine = false)))
            val back = ItemBatch(ItemChange.Create(MILK, true), ItemWrite.Create, 1, 1)
            StepPlans.plan(step, null, 1999, ME, NOTHING) shouldBe StepPlan.Write(back, Add(values), null)
            StepPlans.plan(step, null, 2000, ME, NOTHING) shouldBe StepPlan.ListFull
            StepPlans.plan(step, null, 2000, ME, NotKnown) shouldBe StepPlan.NotKnown
        }

        // World.tap checks each write against her record and the counts against a recount.
        test("random changes of two people: no step writes what she wrote since, any order gives the same stacks") {
            val plans = mutableListOf<StepPlan?>()
            checkAll(500, Arb.long()) { seed ->
                val rnd = Random(seed)
                val world = World("A", "B", "C")
                repeat(25) {
                    when (rnd.nextInt(6)) {
                        0, 1 -> world.randomChange(ME, rnd)
                        2 -> world.randomChange(ANNA, rnd)
                        else -> plans += world.tap(undo = rnd.nextInt(3) > 0, online = rnd.nextBoolean())
                    }
                }
                History.stacks(world.mine.shuffled(rnd)) shouldBe History.stacks(world.mine)
            }
            // The runs reach both answers often, or the property checks less than it says.
            plans.count { it is StepPlan.Write } shouldBeGreaterThan 1000
            plans.count { it == StepPlan.ChangedSince } shouldBeGreaterThan 100
        }

        test("undoing all gives back every value nobody else wrote, and redoing all the last state") {
            checkAll(500, Arb.long()) { seed ->
                val rnd = Random(seed)
                val world = World("A", "B", "C")
                val first = world.state()
                repeat(12) { world.randomChange(if (rnd.nextInt(3) == 0) ANNA else ME, rnd) }
                val last = world.state()
                untilOff { world.tap(online = rnd.nextBoolean()) }
                val byField = { of: ItemValues? -> listOf(of?.have) + ItemField.entries.map { of?.fields?.get(it) } }
                for (id in first.keys + world.items.keys) {
                    val kept = (listOf(null) + ItemField.entries).map { id to it !in world.hers }
                    val (was, now) = byField(first[id]) to byField(world.items[id]?.values)
                    // An item she touched after I added it stays: only the values of the first items go back.
                    if (id in first || kept.all { it }) {
                        now.filterIndexed { i, _ -> kept[i] } shouldBe was.filterIndexed { i, _ -> kept[i] }
                    }
                }
                untilOff { world.tap(undo = false, online = rnd.nextBoolean()) }
                world.state() shouldBe last
            }
        }
    })
