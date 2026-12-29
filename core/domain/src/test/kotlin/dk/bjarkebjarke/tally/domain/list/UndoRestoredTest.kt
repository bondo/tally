package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.ItemChange.Edit
import dk.bjarkebjarke.tally.domain.list.ItemChange.SetHave
import dk.bjarkebjarke.tally.domain.list.ItemField.Name
import dk.bjarkebjarke.tally.domain.list.ItemField.ReReleaseYear
import dk.bjarkebjarke.tally.domain.list.ItemField.ReleaseYear
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

// trace: M2-128.4.2.2.7 ITEM-03.1
// trace: M2-389

/** What is sent of an Undo whose item was on the server already. */
class UndoRestoredTest :
    FunSpec({
        val there = keptItem("milk").copy(releaseYear = 1999)
        val ticked = SetHave("milk", true)
        val none = LaterChanges(null)

        /** What this client did to it in all: it changed everything, and removed it. */
        val all = LaterChanges(null, have = true, fields = ItemField.entries.toSet(), deleted = true)

        fun restored(
            wanted: ListItem,
            later: LaterChanges = none,
            racing: Boolean = false,
            mine: LaterChanges = all,
        ) = CountedWrites.restored(wanted, there, mine, later, racing)

        test("an Undo sends each field and the have that its item has otherwise on the server, and nothing else") {
            val changed = there.copy(name = "Oat milk", have = true, releaseYear = null, reReleaseYear = 2001)
            val table =
                listOf(
                    there to emptyList(),
                    there.copy(updatedBy = "bob", createdBy = null) to emptyList(),
                    there.copy(name = "Oat milk") to listOf(Edit("milk", setOf(Name))),
                    there.copy(have = true) to listOf(ticked),
                    changed to listOf(Edit("milk", setOf(Name, ReleaseYear, ReReleaseYear)), ticked),
                )
            for ((wanted, expected) in table) {
                val batches = restored(wanted)
                withClue("$wanted") {
                    batches.map { it.change } shouldBe expected
                    batches.sumOf { it.haveCountDelta } shouldBe if (wanted.have) 1 else 0
                    batches.sumOf { it.itemCountDelta } shouldBe 0
                }
            }
        }

        test("an Undo leaves what was changed again since, and an item removed again, as they are") {
            val wanted = there.copy(name = "Oat milk", have = true, reReleaseYear = 2001)
            val renamed = LaterChanges.of(Edit("milk", setOf(Name)))
            restored(wanted, renamed).map { it.change } shouldBe listOf(Edit("milk", setOf(ReReleaseYear)), ticked)
            val flipped = LaterChanges.of(SetHave("milk", false))
            restored(wanted, flipped, racing = true).map { it.change } shouldBe
                listOf(Edit("milk", setOf(Name, ReReleaseYear)))
            restored(wanted, LaterChanges.of(ItemChange.Delete("milk")), racing = true) shouldBe emptyList()
        }

        // R1-01 of #1880
        test("what was changed from the removal of an Undo on, once that was refused, counts as changed since") {
            val record = ChangeRecord()
            record.note("l", Edit("milk", setOf(ReleaseYear)))
            record.note("l", ItemChange.Delete("milk"))
            record.note("l", Edit("milk", setOf(Name)))
            val undo = record.note("l", ItemChange.Create("milk", false))
            record.afterRemoval("l", "milk", undo) shouldBe
                LaterChanges(ItemChange.Create("milk", false), fields = setOf(Name))
            record.note("l", ItemChange.Delete("milk"))
            record.afterRemoval("l", "milk", undo) shouldBe LaterChanges.of(ItemChange.Delete("milk"))
        }

        // S2-01 and R2-01 of #1880
        test("a removal takes away what the copy has and what is open here, its Undo adds what was changed since") {
            val (lists, record) = KeptLists() to ChangeRecord()
            val copy = there.copy(name = "Soy milk", have = true) // as another member made it
            val latest = { gone: ListItem? -> lists.latest("l", copy, record, queued = false, gone) }
            val made = { change: ItemChange -> lists.changed("l", record.note("l", change), change, there) }
            lists.seen("l", ListCopy(keptOpen(emptyList()), emptyList()), ListDenial.Held) { true }
            made(ItemChange.Create("milk", false))
            latest(null) shouldBe copy
            made(ItemChange.Delete("milk"))
            latest(there) shouldBe there
            record.note("l", ticked)
            latest(there) shouldBe there.copy(have = true)
            made(ItemChange.Create("milk", false))
            latest(null) shouldBe copy.copy(have = false)
        }

        test("an Undo sends the have also when the server has it, while an older tick or untick is on its way") {
            val untick = CountedWrites.batch(SetHave("milk", false), true)
            restored(there, racing = true) shouldBe listOf(untick)
            restored(there.copy(have = true), racing = true) shouldBe listOf(CountedWrites.batch(ticked, false))
        }

        // trace: M2-128.4.2.2.7 SYNC-02.2
        test("an Undo leaves what only another member changed, and an add found on the server all") {
            val wanted = there.copy(name = "Oat milk", have = true, reReleaseYear = 2001)
            val named = all.copy(have = false, fields = setOf(Name))
            restored(wanted, mine = named).map { it.change } shouldBe listOf(Edit("milk", setOf(Name)))
            restored(wanted, mine = all.copy(fields = emptySet())).map { it.change } shouldBe listOf(ticked)
            restored(wanted, mine = none.copy(deleted = true)) shouldBe emptyList()
            restored(wanted, mine = all.copy(deleted = false)) shouldBe emptyList()
        }
    })
