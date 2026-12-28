package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.HistoryChange.Add
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Remove
import dk.bjarkebjarke.tally.domain.list.HistoryChange.SetHave
import io.kotest.core.spec.IsolationMode
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.time.Instant
import kotlin.random.Random

// trace: M2-379.1 ITEM-06.3

private const val ME = "me"
private const val ANNA = "anna"

private fun milk(by: String) = ListItem("milk", "Milk", false, null, null, by, Instant.EPOCH, Instant.EPOCH, by)

/** What the history of [phone] is told, and what its copy of Milk holds ([copy]). */
private class MilkPhone(
    by: String = ANNA,
) {
    val history = OpenHistory(ME)
    var copy: ListItem? = milk(by)
    private var clock = 0L

    fun seen(vararg milk: ListItem?) =
        milk.forEach { now ->
            copy = now
            history.seen { listOfNotNull(now) }
        }

    /** I change Milk; settled, and seen as my copy then has it. */
    fun mine(
        change: HistoryChange,
        undoes: String? = null,
        redoes: String? = null,
    ): String {
        val id = history.note("milk", copy, change, undoes, redoes).also(history::settled)
        val at = Instant.ofEpochMilli(++clock)
        seen(
            when (change) {
                is Remove -> null
                is Add -> milk(ME).copy(have = change.item.have, updatedAt = at)
                is SetHave -> copy?.copy(have = change.have, updatedAt = at, updatedBy = ME)
                is HistoryChange.Edit -> error("not used here")
            },
        )
        return id
    }

    fun remove() = mine(Remove(checkNotNull(copy).kept(Instant.EPOCH), mine = copy?.createdBy == ME))

    /** I remove Milk, and that is refused: the copy has it again. */
    fun refused(): String {
        val before = copy
        return remove().also {
            history.denied(it)
            seen(before)
        }
    }

    /** What the next Undo or Redo plans on the copy, and does. */
    fun tap(redo: Boolean = false): StepPlan? {
        val step = history.stacks().next(redo) ?: return null
        return history.plan(step, copy, null, 1).also { plan ->
            if (plan is StepPlan.Write) mine(plan.change, step.id.takeIf { !redo }, step.id.takeIf { redo })
        }
    }
}

/** My removal of Milk, answered as denied, whose check finds no Milk on the server: it had landed, for all we know. */
class LandedRemovalTest :
    FunSpec({
        val phone = MilkPhone()
        val history = phone.history
        val undo = { history.stacks().undo.map { it.id } }
        val wrote = { plan: StepPlan? -> plan.shouldBeInstanceOf<StepPlan.Write>().change }

        for (heard in listOf(false, true)) {
            test("it is a step again, and one Undo brings Milk back; the listener heard of it first: $heard") {
                val removal = phone.refused()
                undo() shouldBe emptyList()
                if (heard) phone.seen(null)
                history.resent(removal, gone = true)
                undo() shouldBe listOf(removal)
                history.offered.value shouldBe StepsOffered(undo = true)
                phone.seen(phone.copy) // as it was
                wrote(phone.tap()).shouldBeInstanceOf<Add>()
                phone.tap() shouldBe null
                history.removal("milk")?.last?.undoes shouldBe removal // the snackbar's Undo writes nothing more
                wrote(phone.tap(redo = true)).shouldBeInstanceOf<Remove>()
            }
        }

        test("it stays a step when the listener hears of it after the check") {
            val removal = phone.refused()
            history.resent(removal, gone = true)
            phone.seen(null)
            wrote(phone.tap()).shouldBeInstanceOf<Add>()
        }

        test("Anna's change of Milk in between, seen here, leaves it no step") {
            val ticked = milk(ANNA).copy(have = true, updatedAt = Instant.ofEpochMilli(9))
            val removal = phone.refused()
            phone.seen(ticked, null)
            history.resent(removal, gone = true)
            undo() shouldBe emptyList()
        }

        test("Milk that Anna put back after the check stays as it is") {
            val removal = phone.refused()
            history.resent(removal, gone = true)
            phone.seen(null, milk(ANNA).copy(updatedAt = Instant.ofEpochMilli(9)))
            phone.tap() shouldBe StepPlan.ChangedSince
            undo() shouldBe emptyList()
        }

        test("my tick that Milk had not got from the server yet when I removed it changes nothing") {
            val sent = checkNotNull(phone.copy).copy(have = true, updatedBy = ME, updatedAt = Instant.ofEpochMilli(9))
            val tick = phone.mine(SetHave(true)) // the copy has this phone's estimate of its time
            val removal = phone.remove()
            history.denied(removal)
            phone.seen(sent)
            history.resent(removal, gone = true)
            undo() shouldBe listOf(tick, removal)
            wrote(phone.tap()).shouldBeInstanceOf<Add>()
            wrote(phone.tap()) shouldBe SetHave(false)
        }

        test("the snackbar's Undo is of it, so the button does not remove Milk again") {
            val tick = phone.mine(SetHave(true))
            val removal = phone.refused()
            history.removal("milk") shouldBe null
            history.resent(removal, gone = true)
            phone.seen(null)
            val step = checkNotNull(history.removal("milk"))
            (step.id to step.last.undoes) shouldBe (removal to null)
            phone.mine(Add(milk(ANNA).copy(have = true).kept(Instant.EPOCH)), undoes = step.id)
            undo() shouldBe listOf(tick)
        }

        test("the snackbar's Undo sent before the check answered is of it too, and not one of my adds") {
            // S1-01 of #1824
            val tick = phone.mine(SetHave(true))
            val removal = phone.refused()
            history.waits.checking(removal)
            phone.seen(null) // the listener is first
            val step = checkNotNull(history.removal("milk"))
            (step.id to step.last.undoes) shouldBe (removal to null)
            phone.mine(Add(milk(ANNA).copy(have = true).kept(Instant.EPOCH)), undoes = step.id)
            history.removal("milk")?.last?.undoes shouldBe removal
            history.waits.checked(removal)
            undo() shouldBe listOf(tick)
        }

        test("on a full list its Undo has the room that it made, also while the copy still counts it") {
            // S1-02 of #1824
            val removal = phone.refused()
            history.resent(removal, gone = true)
            val step = history.stacks().undo.single()
            history.plan(step, null, null, CountedWrites.MAX_ITEMS) shouldBe StepPlan.ListFull // of others' items
            wrote(history.plan(step, phone.copy, null, CountedWrites.MAX_ITEMS)).shouldBeInstanceOf<Add>()
        }

        for (seen in listOf(true, false)) {
            test("it is a step also when my tick before it was refused with it; seen before the check: $seen") {
                // R1-01
                val before = phone.copy
                val tick = phone.mine(SetHave(true))
                val removal = phone.remove()
                listOf(tick, removal).forEach(history::denied)
                if (seen) phone.seen(before) // the copy without both
                history.resent(removal, gone = true)
                phone.seen(before)
                undo() shouldBe listOf(removal)
                wrote(phone.tap()).shouldBeInstanceOf<Add>()
            }
        }

        test("my tick with the server's time, seen only after the check, is no change by others") {
            // R1-01
            val tick = phone.mine(SetHave(true)) // the copy has this phone's estimate of its time
            val sent = checkNotNull(phone.copy).copy(updatedAt = Instant.ofEpochMilli(9))
            val removal = phone.remove()
            history.denied(removal)
            history.resent(removal, gone = true)
            phone.seen(sent)
            undo() shouldBe listOf(tick, removal)
            wrote(phone.tap()).shouldBeInstanceOf<Add>()
            phone.seen(phone.copy) // mine again, as it was, but not the one that is gone
            wrote(phone.tap()) shouldBe SetHave(false)
        }

        test("an Undo of my add, found gone too, stands: Redo brings Milk back") {
            val added = MilkPhone(ME).apply { seen(null) }
            val add = added.mine(Add(milk(ME).kept(Instant.EPOCH)))
            val copy = added.copy
            val removal = added.mine(Remove(milk(ME).kept(Instant.EPOCH), mine = true), undoes = add)
            added.history.denied(removal)
            added.seen(copy)
            added.history.resent(removal, gone = true)
            added.history.offered.value shouldBe StepsOffered(redo = true)
            wrote(added.tap(redo = true)).shouldBeInstanceOf<Add>()
        }

        test("a Redo of a removal, found gone too, stands: Undo brings Milk back") {
            val removal = phone.remove()
            phone.tap()
            val copy = phone.copy
            val again = phone.mine(Remove(milk(ME).kept(Instant.EPOCH), mine = false), redoes = removal)
            history.denied(again)
            phone.seen(copy)
            history.resent(again, gone = true)
            history.offered.value shouldBe StepsOffered(undo = true)
            wrote(phone.tap()).shouldBeInstanceOf<Add>()
        }

        for (checked in listOf(false, true)) {
            test("an Undo of the snackbar that is checked itself leaves no step below it; after the check: $checked") {
                val removal = phone.refused()
                if (checked) history.resent(removal, gone = true)
                val add = phone.mine(Add(milk(ANNA).kept(Instant.EPOCH)))
                history.denied(add) // its own check, till it is sent
                if (!checked) history.resent(removal, gone = true)
                undo() shouldBe emptyList()
                history.resent(add)
                undo() shouldBe listOf(add)
                phone.tap() shouldBe StepPlan.ChangedSince
                phone.tap() shouldBe null
            }
        }

        test("a tap made while it is checked waits, and is of it; a second one goes to no other change") {
            val removal = phone.refused()
            history.waits.checking(removal)
            val taps = List(2) { StepTap(history, redo = false).also(StepTap::waiting) }
            taps.map { it.known } shouldBe listOf(false, false)
            history.resent(removal, gone = true)
            history.waits.checked(removal)
            taps.map { Triple(it.known, it.lost, it.next?.id) } shouldBe List(2) { Triple(true, null, removal) }
            phone.tap()
            taps.last().run { Triple(known, lost, next) } shouldBe Triple(true, null, null)
        }

        for (heard in listOf(false, true)) {
            test("an Undo of it refused as the list is full can be taken once there is room; heard of it: $heard") {
                val removal = phone.refused()
                history.resent(removal, gone = true)
                val copy = phone.copy.takeUnless { heard } // what it has again without the Undo
                phone.seen(copy)
                val add = phone.mine(Add(milk(ANNA).kept(Instant.EPOCH)), undoes = removal)
                history.denied(add)
                phone.seen(copy)
                history.denied(add, full = true)
                phone.seen(copy)
                undo() shouldBe listOf(removal)
                wrote(phone.tap()).shouldBeInstanceOf<Add>()
            }
        }

        test("removed once more while the copy still has it, only the last removal is a step") {
            val first = phone.refused()
            history.resent(first, gone = true)
            val second = phone.refused()
            history.resent(second, gone = true)
            undo() shouldBe listOf(second)
            wrote(phone.tap()).shouldBeInstanceOf<Add>()
            phone.tap() shouldBe null
        }

        // Property: found gone, it is undone and redone, with all before it, as a removal that was answered as landed.
        test("random changes before it and late snapshots: the same steps as when it was not refused") {
            var steps = 0
            checkAll(500, Arb.long()) { seed ->
                val plans =
                    listOf(false, true).map { refused ->
                        val rnd = Random(seed)
                        val random = MilkPhone(listOf(ME, ANNA).random(rnd))
                        repeat(rnd.nextInt(4)) {
                            if (rnd.nextInt(3) == 0) random.tap() else random.mine(SetHave(random.copy?.have == false))
                        }
                        if (refused) {
                            val removal = random.refused()
                            val late = rnd.nextBoolean()
                            repeat(rnd.nextInt(3)) { random.seen(random.copy) }
                            if (!late) random.seen(null)
                            random.history.resent(removal, gone = true)
                            repeat(rnd.nextInt(3)) { random.seen(random.copy) }
                            if (late && rnd.nextBoolean()) random.seen(null)
                        } else {
                            random.remove()
                        }
                        generateSequence { random.tap() }.toList() + generateSequence { random.tap(redo = true) }
                    }
                plans.last() shouldBe plans.first()
                steps += plans.last().count { it is StepPlan.Write }
            }
            steps shouldBeGreaterThan 1000
        }
    }) {
    override fun isolationMode() = IsolationMode.InstancePerTest
}
