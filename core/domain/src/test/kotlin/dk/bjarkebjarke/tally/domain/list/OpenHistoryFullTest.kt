package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.HistoryChange.Add
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Remove
import dk.bjarkebjarke.tally.domain.list.HistoryChange.SetHave
import io.kotest.core.spec.IsolationMode
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Instant

// trace: M3-04.2 ITEM-06.3 ITEM-06.8

/** An [OpenHistory] whose add the server refused as the list was full. */
class OpenHistoryFullTest :
    FunSpec({
        val milk = ListItem("milk", "Milk", true, null, null, "me", Instant.EPOCH, Instant.EPOCH, "me")
        val removal = Remove(milk.kept(Instant.EPOCH), mine = true)
        val back = Add(removal.item)
        val history = OpenHistory("me")
        val noted = { id: String, item: ListItem?, change: HistoryChange, undoes: String? ->
            history.note(id, item, change, undoes).also(history::settled)
        }
        val removed = { noted("milk", milk, removal, null).let { history.stacks().undo.last() } }
        val seen = { now: ListItem? -> history.seen { listOfNotNull(now) } }
        val refused = { undo: String, meanwhile: () -> Unit ->
            history.denied(undo)
            seen(null) // the copy is without it again
            meanwhile()
            history.denied(undo, full = true)
        }
        val hers = milk.copy(updatedBy = "anna")

        test("its Undo can be taken once there is room, and the step before it after that") {
            noted("milk", milk.copy(have = false), SetHave(true), null)
            val step = removed()
            val undo = noted("milk", null, back, step.id)
            noted("bread", milk.copy(id = "bread"), SetHave(false), null) // another item, meanwhile
            refused(undo) {}
            history.plan(step, null, null, CountedWrites.MAX_ITEMS) shouldBe StepPlan.ListFull
            history.plan(step, null, null, 0).shouldBeInstanceOf<StepPlan.Write>()
            noted("milk", null, back, step.id)
            val ticked = history.stacks().undo.first()
            history.plan(ticked, milk, null, 1).shouldBeInstanceOf<StepPlan.Write>()
        }

        test("what others did to the item before it still counts") {
            val step = removed()
            listOf(hers, null).forEach(seen)
            history.plan(step, null, null, 0) shouldBe StepPlan.ChangedSince // dropped
            refused(noted("milk", null, back, step.id)) {} // the snackbar's, which does not ask
            history.stacks().undo shouldBe emptyList()
            history.plan(step, null, null, 0) shouldBe StepPlan.ChangedSince
        }

        test("what others did to the item after the refusal counts too") {
            val step = removed()
            refused(noted("milk", null, back, step.id)) { listOf(hers, null).forEach(seen) }
            history.plan(step, null, null, 0) shouldBe StepPlan.ChangedSince
        }

        test("a tick refused before it still keeps an older one from taking off theirs") {
            noted("milk", milk.copy(have = false), SetHave(true), null)
            noted("milk", milk, SetHave(false), null)
            val ticked = history.stacks().undo.first()
            val refusedTick = noted("milk", milk.copy(have = false), SetHave(true), null)
            val step = removed()
            val undo = noted("milk", null, back, step.id)
            history.denied(refusedTick)
            refused(undo) {}
            noted("milk", null, back, step.id) // there is room again
            history.plan(ticked, milk, null, 1) shouldBe StepPlan.ChangedSince
        }

        test("an older write of the item refused after it ends that") {
            val step = removed()
            refused(noted("milk", null, back, step.id)) {
                history.denied(step.id)
                history.resent(step.id)
            }
            history.plan(step, null, null, 0) shouldBe StepPlan.ChangedSince
        }

        test("its Undo can be taken also when no snapshot came, and when it was tapped before the answer") {
            val step = removed()
            val undo = noted("milk", null, back, step.id)
            history.denied(undo)
            history.denied(undo, full = true) // the list was not read meanwhile
            history.plan(step, null, null, 0).shouldBeInstanceOf<StepPlan.Write>()
            refused(noted("milk", null, back, step.id)) {
                history.plan(step, null, null, 0) shouldBe StepPlan.ChangedSince
                history.stacks().undo shouldBe emptyList()
            }
            history.stacks().undo shouldBe listOf(step)
            history.plan(step, null, null, 0).shouldBeInstanceOf<StepPlan.Write>()
        }

        test("a write of mine on the item that came back ends that") {
            val step = removed()
            val undo = noted("milk", null, back, step.id)
            history.denied(noted("milk", milk, SetHave(false), null))
            refused(undo) {}
            history.plan(step, null, null, 0) shouldBe StepPlan.ChangedSince
        }
    }) {
    override fun isolationMode() = IsolationMode.InstancePerTest
}
