package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.HistoryChange.Add
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Edit
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Remove
import dk.bjarkebjarke.tally.domain.list.HistoryChange.SetHave
import dk.bjarkebjarke.tally.testing.FakeItems
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import java.time.Instant

// trace: M3-04.1 ITEM-06.1 ITEM-06.4 ITEM-06.5 ITEM-06.7 ITEM-06.8 ITEM-07.1 ITEM-07.2

private val LIST = TallyList("l1", ListKind.COLLECTION, "L", "me", null, Instant.EPOCH, Instant.EPOCH, 1, 0)
private val ALIEN = ListItem("i1", "Alien", false, 1979, null, "anna", Instant.EPOCH, Instant.EPOCH, "anna")

private suspend fun FakeItems.now() = open("l1").first() as OpenList.Open

/** What a user sees of the list: each item's id, fields, have, adder and createdAt, and the counts. */
private suspend fun FakeItems.state() =
    now().let { (list, items) ->
        Triple(items.associate { it.id to it.kept(it.createdAt) }, list.itemCount, list.haveCount)
    }

private fun opened(
    list: TallyList = LIST,
    test: suspend (FakeItems) -> Unit,
) = runTest {
    val items = FakeItems("me")
    items.seed(list, listOf(ALIEN))
    items.now()
    test(items)
}

/** The contract of Undo and Redo (M3-04.1) on [FakeItems], as [ItemsTest]; Firestore's is on the emulators. */
class ItemStepsTest :
    FunSpec({
        test("an add, a Save's edit and tick, and a delete go back one tap at a time, and on again") {
            opened { items ->
                val states = mutableListOf(items.state())
                items.steps.undo("l1") shouldBe ItemStep.Nothing
                val id = (items.add("l1", ItemFields(" Aliens ", 1986), have = true) as ItemAdd.Added).id
                states += items.state()
                items.save("l1", ALIEN, ItemFields("Alien 1"), have = true)
                states += items.state()
                items.delete("l1", "i1")
                states += items.state()
                items.steps.offered("l1").first() shouldBe StepsOffered(undo = true)

                val old = ItemFields("Alien", 1979)
                val new = ItemFields("Alien 1")
                val gone = ALIEN.copy(name = "Alien 1", releaseYear = null, have = true).kept(Instant.EPOCH)
                items.steps.undo("l1") shouldBe ItemStep.Done(Add(gone), "Alien 1")
                items
                    .now()
                    .items
                    .single { it.id == "i1" }
                    .createdBy shouldBe null // Anna added it (M3.md H8)
                items.state() shouldBe states[2]
                items.steps.undo("l1") shouldBe ItemStep.Done(SetHave(false), "Alien 1")
                items.steps.undo("l1") shouldBe ItemStep.Done(Edit(new, old), "Alien 1")
                items.state() shouldBe states[1]
                val added = items.now().items.single { it.id == id }
                items.steps.undo("l1") shouldBe
                    ItemStep.Done(Remove(added.kept(added.createdAt), mine = true), "Aliens")
                items.state() shouldBe states[0]
                items.steps.undo("l1") shouldBe ItemStep.Nothing
                items.steps.offered("l1").first() shouldBe StepsOffered(redo = true)

                items.steps.redo("l1") shouldBe ItemStep.Done(Add(added.kept(added.createdAt)), "Aliens")
                items
                    .now()
                    .items
                    .single { it.id == id }
                    .createdBy shouldBe "me"
                items.steps.redo("l1") shouldBe ItemStep.Done(Edit(old, new), "Alien")
                items.steps.redo("l1") shouldBe ItemStep.Done(SetHave(true), "Alien 1")
                items.state() shouldBe states[2]
                items.steps.redo("l1") shouldBe ItemStep.Done(Remove(gone, mine = false), "Alien 1")
                items.state() shouldBe states[3]
                items.steps.redo("l1") shouldBe ItemStep.Nothing
            }
        }

        // trace: M3-04.1 ITEM-06.3
        test("a change of someone else since is not written over: the step is dropped and the next tap goes on") {
            opened { items ->
                items.setHave("l1", "i1", true)
                items.save("l1", items.now().items.single(), ItemFields("Alien 1", 1979), have = true)
                val hers =
                    items
                        .now()
                        .items
                        .single()
                        .copy(name = "Alien 2", updatedBy = "anna")
                items.seed(items.now().list, listOf(hers))
                items.steps.undo("l1") shouldBe ItemStep.ChangedSince("Alien 2")
                items.steps.undo("l1") shouldBe ItemStep.Done(SetHave(false), "Alien 2")
                items.steps.redo("l1") shouldBe ItemStep.Done(SetHave(true), "Alien 2")
                items.setHave("l1", "i1", false) // a new change of mine ends the redo
                items.steps.redo("l1") shouldBe ItemStep.Nothing
            }
        }

        test("on a full list a removal stays till there is room") {
            opened { items ->
                items.delete("l1", "i1")
                val list = items.now().list
                items.seed(list.copy(itemCount = CountedWrites.MAX_ITEMS))
                items.steps.undo("l1") shouldBe ItemStep.ListFull
                items.seed(list.copy(itemCount = CountedWrites.MAX_ITEMS - 1))
                items.steps.undo("l1") shouldBe ItemStep.Done(Add(ALIEN.kept(Instant.EPOCH)), "Alien")
            }
        }

        // trace: M3-04.1 LIST-01.8
        test("a list that is read-only, closed, gone or never opened takes nothing back") {
            opened { items ->
                items.steps.undo("nope") shouldBe ItemStep.Failed
                items.setHave("l1", "i1", true)
                val open = items.now()
                items.seed(open.list.copy(schemaVersion = ListSchema.KNOWN_VERSION + 1L), open.items)
                items.steps.undo("l1") shouldBe ItemStep.ReadOnly
                items.seed(open.list, open.items)
                items.steps.close("l1")
                items.steps.offered("l1").first() shouldBe StepsOffered()
                items.steps.undo("l1") shouldBe ItemStep.Nothing
                items.now().items shouldBe open.items
                items.seed(open.list.copy(deleting = true), open.items)
                items.steps.undo("l1") shouldBe ItemStep.Failed
            }
        }

        // trace: M3-04.1 ITEM-03.1
        test("the snackbar's Undo and Undo take the same removal back once, whichever comes first") {
            opened { items ->
                val deleted = (items.delete("l1", "i1") as ItemDelete.Deleted).item
                items.undo("l1", deleted) shouldBe ItemUndo.Queued
                items.steps.offered("l1").first() shouldBe StepsOffered(redo = true)
                items.steps.redo("l1") // removed again
                items.steps.undo("l1")
                items.seed(items.now().list, emptyList()) // someone else removed it since
                items.undo("l1", deleted) shouldBe ItemUndo.Queued
                items.now().items shouldBe emptyList()
            }
        }
    })
