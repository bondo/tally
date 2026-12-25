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
        val refused = { undo: String ->
            history.denied(undo)
            history.seen { emptyList() } // the copy is without it again
            history.denied(undo, full = true)
        }

        test("its Undo can be taken once there is room, and the step before it after that") {
            noted("milk", milk.copy(have = false), SetHave(true), null)
            val step = removed()
            val undo = noted("milk", null, back, step.id)
            noted("bread", milk.copy(id = "bread"), SetHave(false), null) // another item, meanwhile
            refused(undo)
            history
                .stacks()
                .undo
                .map { it.id }
                .contains(undo) shouldBe false
            history.plan(step, null, null, CountedWrites.MAX_ITEMS) shouldBe StepPlan.ListFull
            history.plan(step, null, null, 0).shouldBeInstanceOf<StepPlan.Write>()
            noted("milk", null, back, step.id)
            val ticked = history.stacks().undo.first()
            history.plan(ticked, milk, null, 1).shouldBeInstanceOf<StepPlan.Write>()
        }

        test("what others did to the item before it still counts") {
            val step = removed()
            listOf(listOf(milk.copy(updatedBy = "anna")), emptyList()).forEach { now -> history.seen { now } }
            refused(noted("milk", null, back, step.id)) // the snackbar's, which does not ask
            history.plan(step, null, null, 0) shouldBe StepPlan.ChangedSince
        }

        test("a write of mine on the item that came back ends that") {
            val step = removed()
            val undo = noted("milk", null, back, step.id)
            history.denied(noted("milk", milk, SetHave(false), null))
            refused(undo)
            history.plan(step, null, null, 0) shouldBe StepPlan.ChangedSince
        }
    }) {
    override fun isolationMode() = IsolationMode.InstancePerTest
}
