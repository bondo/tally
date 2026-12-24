package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.HistoryChange.Add
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Edit
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Remove
import dk.bjarkebjarke.tally.domain.list.HistoryChange.SetHave
import dk.bjarkebjarke.tally.testing.FakeItems
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import java.time.Instant
import kotlin.random.Random

// trace: M3-04.3 ITEM-06.1 ITEM-06.4 ITEM-06.5 ITEM-06.7 ITEM-07.1 ITEM-07.2

private val LIST = TallyList("l1", ListKind.COLLECTION, "L", "me", null, Instant.EPOCH, Instant.EPOCH, 1, 0)
private val ALIEN = ListItem("i1", "Alien", false, 1979, null, "anna", Instant.EPOCH, Instant.EPOCH, "anna")

private suspend fun FakeItems.now() = open("l1").first() as OpenList.Open

private suspend fun FakeItems.item(id: String = "i1") = now().items.single { it.id == id }

private suspend fun FakeItems.offered() = steps.offered("l1").first()

/** What a user sees of the list: each item's id, fields, have and createdAt, and the counts. */
private suspend fun FakeItems.state() =
    now().let { (list, items) ->
        Triple(items.associate { it.id to it.kept(it.createdAt) }, list.itemCount, list.haveCount)
    }

private fun opened(test: suspend TestScope.(FakeItems) -> Unit) =
    runTest {
        val items = FakeItems("me")
        items.seed(LIST, listOf(ALIEN))
        items.now()
        test(items)
    }

/** A change of mine of a random item, or none when it would write nothing. */
private suspend fun FakeItems.random(rnd: Random) {
    val item = now().items.randomOrNull(rnd)
    val fields = ItemFields("Film ${rnd.nextInt(3)}", rnd.nextInt(1979, 1981))
    when {
        item == null || rnd.nextInt(4) == 0 -> add("l1", fields, rnd.nextBoolean())
        rnd.nextInt(4) == 0 -> delete("l1", item.id)
        rnd.nextBoolean() -> setHave("l1", item.id, rnd.nextBoolean())
        else -> save("l1", item, fields, rnd.nextBoolean())
    }
}

/** The contract of Undo and Redo (M3-04.3) on [FakeItems], as [ItemsTest]; Firestore's is on the emulators. */
class ItemStepsTest :
    FunSpec({
        test("an add, a Save's edit and tick, and a delete go back one tap at a time, and on again") {
            opened { items ->
                val states = mutableListOf(items.state())
                items.steps.undo("l1") shouldBe ItemStep.Nothing
                val id = (items.add("l1", ItemFields(" Aliens ", 1986), have = true) as ItemAdd.Added).id
                states += items.state()
                items.save("l1", ALIEN, ItemFields(" Alien 1 "), have = true)
                states += items.state()
                items.delete("l1", "i1")
                states += items.state()
                items.offered() shouldBe StepsOffered(undo = true)

                val old = ItemFields("Alien", 1979)
                val new = ItemFields("Alien 1")
                val gone = ALIEN.copy(name = "Alien 1", releaseYear = null, have = true).kept(Instant.EPOCH)
                items.steps.undo("l1") shouldBe ItemStep.Done(Add(gone), "Alien 1")
                items.item().createdBy shouldBe null // Anna added it (M3.md H8)
                items.state() shouldBe states[2]
                items.steps.undo("l1") shouldBe ItemStep.Done(SetHave(false), "Alien 1")
                items.steps.undo("l1") shouldBe ItemStep.Done(Edit(new, old), "Alien 1")
                items.state() shouldBe states[1]
                val added = items.item(id).run { kept(createdAt) }
                items.steps.undo("l1") shouldBe ItemStep.Done(Remove(added, mine = true), "Aliens")
                items.state() shouldBe states[0]
                items.steps.undo("l1") shouldBe ItemStep.Nothing
                items.offered() shouldBe StepsOffered(redo = true)

                items.steps.redo("l1") shouldBe ItemStep.Done(Add(added), "Aliens")
                items.item(id).createdBy shouldBe "me"
                items.steps.redo("l1") shouldBe ItemStep.Done(Edit(old, new), "Alien")
                items.steps.redo("l1") shouldBe ItemStep.Done(SetHave(true), "Alien 1")
                items.state() shouldBe states[2]
                items.steps.redo("l1") shouldBe ItemStep.Done(Remove(gone, mine = false), "Alien 1")
                items.state() shouldBe states[3]
                items.steps.redo("l1") shouldBe ItemStep.Nothing
            }
        }

        test("undoing all of any changes of mine gives back the first state, and redoing all each one on the way") {
            checkAll(200, Arb.long()) { seed ->
                val rnd = Random(seed)
                opened { items ->
                    repeat(8) { items.random(rnd) }
                    val states = mutableListOf(items.state())
                    while (items.steps.undo("l1") != ItemStep.Nothing) states += items.state()
                    states.last() shouldBe Triple(mapOf("i1" to ALIEN.kept(Instant.EPOCH)), 1, 0)
                    states.dropLast(1).reversed().forEach {
                        items.steps.redo("l1").shouldBeInstanceOf<ItemStep.Done>()
                        items.state() shouldBe it
                    }
                    items.steps.redo("l1") shouldBe ItemStep.Nothing
                }
            }
        }

        test("what writes nothing is no step") {
            opened { items ->
                items.add("l1", ItemFields(" "))
                items.add("l1", ItemFields("Aliens", 1800))
                items.save("l1", ALIEN, ALIEN.fields, have = false)
                items.save("l1", ALIEN.copy(id = "gone"), ItemFields("Aliens"), have = true)
                items.setHave("l1", "i1", false)
                items.delete("l1", "gone")
                items.undo("l1", ALIEN)
                items.offered() shouldBe StepsOffered()
            }
        }

        // trace: M3-04.3 ITEM-06.3
        test("a change of someone else since is not written over: the step is dropped and the next tap goes on") {
            opened { items ->
                items.setHave("l1", "i1", true)
                items.save("l1", items.item(), ItemFields("Alien 1", 1979), have = true)
                val hers = items.item().copy(name = "Alien 2", updatedBy = "anna")
                items.seed(items.now().list, listOf(hers))
                items.steps.undo("l1") shouldBe ItemStep.ChangedSince("Alien 2")
                items.now().items shouldBe listOf(hers)
                items.steps.undo("l1") shouldBe ItemStep.Done(SetHave(false), "Alien 2")
                items.steps.redo("l1") shouldBe ItemStep.Done(SetHave(true), "Alien 2")
                items.steps.undo("l1")
                items.setHave("l1", "i1", true) // a new change of mine ends the redo
                items.steps.redo("l1") shouldBe ItemStep.Nothing
            }
        }

        // trace: M3-04.3 ITEM-06.3
        test("a tick someone else took off and put on again is theirs, also below a later change of mine (H4 b)") {
            opened { items ->
                items.setHave("l1", "i1", true)
                val (list, mine) = items.now()
                for (have in listOf(false, true)) {
                    items.seed(list, listOf(mine.single().copy(have = have, updatedBy = "anna")))
                }
                items.save("l1", items.item(), ItemFields("Aliens", 1979), have = true)
                items.steps.undo("l1").shouldBeInstanceOf<ItemStep.Done>()
                items.steps.undo("l1") shouldBe ItemStep.ChangedSince("Alien")
                items.item().kept(null) shouldBe ALIEN.copy(have = true).kept(null)
            }
        }

        test("an edit goes back to the item as its sheet opened it") {
            opened { items ->
                items.seed(LIST, listOf(ALIEN.copy(name = "Alien 2", updatedBy = "anna"))) // while my sheet was open
                items.save("l1", ALIEN, ItemFields("Alien 3", 1979), have = false)
                val back = Edit(ItemFields("Alien 3", 1979), ItemFields("Alien", 1979))
                items.steps.undo("l1") shouldBe ItemStep.Done(back, "Alien 3")
                items.now().list shouldBe LIST // an edit is not counted
            }
        }

        // trace: M3-04.3 ITEM-06.8
        test("on a full list an item does not come back, and its step stays till there is room") {
            for (redo in listOf(false, true)) {
                opened { items ->
                    val tap = suspend { if (redo) items.steps.redo("l1") else items.steps.undo("l1") }
                    if (redo) items.add("l1", ItemFields("Aliens")) else items.delete("l1", "i1")
                    if (redo) items.steps.undo("l1")
                    val (list, left) = items.now()
                    val full = OpenList.Open(list.copy(itemCount = CountedWrites.MAX_ITEMS), left)
                    items.seed(full.list, left)
                    tap() shouldBe ItemStep.ListFull
                    items.now() shouldBe full
                    items.offered() shouldBe StepsOffered(undo = !redo, redo = redo)
                    items.seed(list.copy(itemCount = CountedWrites.MAX_ITEMS - 1), left)
                    tap().shouldBeInstanceOf<ItemStep.Done>()
                    items.now().list.itemCount shouldBe CountedWrites.MAX_ITEMS
                }
            }
        }

        // trace: M3-04.3 LIST-01.8
        test("a list that is read-only, closed or gone takes nothing back") {
            opened { items ->
                items.steps.undo("nope") shouldBe ItemStep.Failed
                items.setHave("l1", "i1", true)
                val open = items.now()
                items.seed(open.list.copy(schemaVersion = ListSchema.KNOWN_VERSION + 1L), open.items)
                items.steps.undo("l1") shouldBe ItemStep.ReadOnly
                items.seed(open.list.copy(deleting = true), open.items)
                items.steps.undo("l1") shouldBe ItemStep.Failed
                items.seed(open.list, open.items)
                items.offered() shouldBe StepsOffered(undo = true) // the step stayed
                items.steps.close("l1")
                items.offered() shouldBe StepsOffered()
                items.steps.undo("l1") shouldBe ItemStep.Nothing
                items.now().items shouldBe open.items
            }
        }

        test("each list has its own steps, from when it is opened") {
            opened { items ->
                items.seed(LIST.copy(id = "l2"), listOf(ALIEN))
                items.setHave("l2", "i1", true)
                items.setHave("l1", "i1", true)
                items.steps.undo("l2") shouldBe ItemStep.Nothing
                items.open("l2").first()
                items.steps.undo("l2") shouldBe ItemStep.Nothing
                items.steps.close("l2")
                items.steps.undo("l1") shouldBe ItemStep.Done(SetHave(false), "Alien")
            }
        }

        // trace: M3-04.3 ITEM-03.1
        test("the snackbar's Undo takes its removal back as a step, unless Undo did, also on a list full since") {
            opened { items ->
                val deleted = (items.delete("l1", "i1") as ItemDelete.Deleted).item
                items.undo("l1", deleted) shouldBe ItemUndo.Queued
                items.item().createdBy shouldBe null // as UndoAdder: Anna, on a list of mine that is not shared
                items.offered() shouldBe StepsOffered(redo = true)
                items.steps.redo("l1") // removed again, so the snackbar has it to take back
                items.undo("l1", deleted) shouldBe ItemUndo.Queued
                items.item().kept(null) shouldBe ALIEN.kept(null)
                items.steps.redo("l1")
                items.steps.undo("l1") shouldBe ItemStep.Done(Add(ALIEN.kept(Instant.EPOCH)), "Alien")
                for (count in listOf(0, CountedWrites.MAX_ITEMS)) {
                    items.seed(LIST.copy(itemCount = count), emptyList()) // someone else removed it since
                    items.undo("l1", deleted) shouldBe ItemUndo.Queued
                    items.now().items shouldBe emptyList()
                }
            }
        }

        // Who waits on the main thread is resumed in place, before the write returns.
        @OptIn(ExperimentalCoroutinesApi::class)
        test("a tap as soon as the button is on, or the list shows the write, waits for that write") {
            val waits =
                listOf<suspend (FakeItems) -> Unit>(
                    { items -> items.steps.offered("l1").first { it.undo } },
                    { items -> items.open("l1").first { (it as OpenList.Open).items.single().have } },
                )
            for (wait in waits) {
                opened { items ->
                    var tap: ItemStep? = null
                    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                        wait(items)
                        tap = items.steps.undo("l1")
                    }
                    items.setHave("l1", "i1", true)
                    tap shouldBe ItemStep.Done(SetHave(false), "Alien")
                    items.steps.redo("l1") shouldBe ItemStep.Done(SetHave(true), "Alien")
                }
            }
        }
    })
