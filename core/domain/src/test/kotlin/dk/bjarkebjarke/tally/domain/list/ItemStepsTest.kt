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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import java.time.Instant
import kotlin.random.Random

// trace: M3-04.3 ITEM-06.1 ITEM-06.4 ITEM-06.7 ITEM-07.1 ITEM-07.2 ITEM-07.4
// trace: M3-04.4
// trace: M3-28 ITEM-06.3 ITEM-07.1 ITEM-07.2

private val LIST = TallyList("l1", ListKind.COLLECTION, "L", "me", null, Instant.EPOCH, Instant.EPOCH, 1, 0)
private val ALIEN = ListItem("i1", "Alien", false, 1979, null, "anna", Instant.EPOCH, Instant.EPOCH, "anna")

private suspend fun FakeItems.now() = open("l1").first() as OpenList.Open

private suspend fun FakeItems.item(id: String = "i1") = now().items.single { it.id == id }

private suspend fun FakeItems.offered() = steps.offered("l1").first()

/** What a user sees of the list, by id: each item's values, and whether I added it (M3.md H8); and the counts. */
private suspend fun FakeItems.state() =
    now().let { (list, items) ->
        val shown = items.associate { it.id to (it.kept(it.createdAt) to (it.createdBy == "me")) }
        Triple(shown, list.itemCount, list.haveCount)
    }

private fun opened(test: suspend TestScope.(FakeItems) -> Unit) =
    runTest {
        val items = FakeItems("me")
        items.seed(LIST, listOf(ALIEN))
        items.now()
        test(items)
    }

private val HERS = List(30) { ALIEN.copy(id = "t$it", name = "Tick $it") }

/** The list with [HERS] too, and [done] by me to each; Anna then took all of that back. */
private suspend fun FakeItems.takenBackByAnna(done: suspend (String) -> Unit) {
    HERS.forEach { done(it.id) }
    val left = now().items.filter { item -> HERS.none { it.id == item.id } }
    seed(now().list, left + HERS.map { it.copy(updatedBy = "anna") })
}

/** A change of mine of a random item, or none when it would write nothing. */
private suspend fun FakeItems.random(rnd: Random) {
    val item = now().items.randomOrNull(rnd)
    val fields = ItemFields("Film ${rnd.nextInt(3)}", rnd.nextInt(1979, 1981), rnd.nextInt(2003, 2005))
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
                val added = items.item(id).run { kept(createdAt) }
                states += items.state()
                items.save("l1", ALIEN, ItemFields(" Alien 1 "), have = true)
                states += items.state()
                items.delete("l1", id)
                states += items.state()
                items.offered() shouldBe StepsOffered(undo = true)

                val new = ItemFields("Alien 1")
                items.steps.undo("l1") shouldBe ItemStep.Done(Add(added), "Aliens")
                items.state() shouldBe states[2] // I am its adder again (M3.md H8)
                items.steps.undo("l1") shouldBe ItemStep.Done(SetHave(false), "Alien 1")
                items.steps.undo("l1") shouldBe ItemStep.Done(Edit(new, ALIEN.fields), "Alien 1")
                items.state() shouldBe states[1]
                items.steps.undo("l1") shouldBe ItemStep.Done(Remove(added, mine = true), "Aliens")
                items.state() shouldBe states[0]
                items.steps.undo("l1") shouldBe ItemStep.Nothing
                items.offered() shouldBe StepsOffered(redo = true)

                items.steps.redo("l1") shouldBe ItemStep.Done(Add(added), "Aliens")
                items.steps.redo("l1") shouldBe ItemStep.Done(Edit(ALIEN.fields, new), "Alien")
                items.steps.redo("l1") shouldBe ItemStep.Done(SetHave(true), "Alien 1")
                items.state() shouldBe states[2]
                items.steps.redo("l1") shouldBe ItemStep.Done(Remove(added, mine = true), "Aliens")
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
                    states.last() shouldBe Triple(mapOf("i1" to (ALIEN.kept(Instant.EPOCH) to false)), 1, 0)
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
        test("a change of someone else since is not written over: the step is dropped and the same tap goes on") {
            opened { items ->
                items.setHave("l1", "i1", true)
                items.save("l1", items.item(), ItemFields("Alien 1", 1979), have = true)
                val hers = items.item().copy(name = "Alien 2", updatedBy = "anna")
                items.seed(items.now().list, listOf(hers))
                items.steps.undo("l1") shouldBe ItemStep.Skipped(1, ItemStep.Done(SetHave(false), "Alien 2"))
                items.item().kept(null) shouldBe hers.copy(have = false).kept(null)
                items.item().updatedAt shouldBe items.now().list.updatedAt // both moved on, as a tick does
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

        for ((what, older) in listOf("an older rename" to true, "nothing older" to false)) {
            test("one tap passes over 30 ticks that someone else unticked since, with $what") {
                opened { items ->
                    items.seed(LIST, listOf(ALIEN) + HERS)
                    if (older) items.save("l1", ALIEN, ItemFields("Aliens", 1979), have = false)
                    items.takenBackByAnna { items.setHave("l1", it, true) }
                    val renamed = ItemStep.Done(Edit(ItemFields("Aliens", 1979), ALIEN.fields), "Aliens")
                    val end = if (older) renamed else ItemStep.Nothing
                    items.steps.undo("l1") shouldBe ItemStep.Skipped(30, end)
                    items.now().items.map { it.kept(null) } shouldBe (listOf(ALIEN) + HERS).map { it.kept(null) }
                    items.offered() shouldBe StepsOffered(redo = older)
                    items.steps.undo("l1") shouldBe ItemStep.Nothing // said once
                }
            }
        }

        test("one tap on Redo passes over 30 ticks that someone else ticked since, to the change undone before them") {
            opened { items ->
                items.seed(LIST, listOf(ALIEN) + HERS)
                HERS.forEach { items.setHave("l1", it.id, true) }
                items.setHave("l1", "i1", true)
                repeat(31) { items.steps.undo("l1").shouldBeInstanceOf<ItemStep.Done>() }
                val (list, mine) = items.now()
                items.seed(list, mine.take(2) + mine.drop(2).map { it.copy(have = true, updatedBy = "anna") })
                items.steps.redo("l1") shouldBe ItemStep.Done(SetHave(true), "Tick 0")
                items.steps.redo("l1") shouldBe ItemStep.Skipped(29, ItemStep.Done(SetHave(true), "Alien"))
                items.offered() shouldBe StepsOffered(undo = true)
            }
        }

        test("a removal that finds the list full after changes passed over stays, and is taken once there is room") {
            opened { items ->
                items.seed(LIST, listOf(ALIEN) + HERS)
                items.delete("l1", "i1")
                items.takenBackByAnna { items.setHave("l1", it, true) }
                val (list, left) = items.now()
                items.seed(list.copy(itemCount = CountedWrites.MAX_ITEMS), left)
                items.steps.undo("l1") shouldBe ItemStep.Skipped(30, ItemStep.ListFull)
                items.steps.undo("l1") shouldBe ItemStep.ListFull
                items.seed(list, left)
                (items.steps.undo("l1") as ItemStep.Done).name shouldBe "Alien"
            }
        }

        test("of two quick taps the first passes over all that is gone, and the second is of the change before") {
            opened { items ->
                items.seed(LIST, listOf(ALIEN) + HERS)
                items.save("l1", ALIEN, ItemFields("Aliens", 1979), have = true)
                items.takenBackByAnna { items.setHave("l1", it, true) }
                val taps = List(2) { async { items.steps.undo("l1") } }.awaitAll()
                taps.first() shouldBe ItemStep.Skipped(30, ItemStep.Done(SetHave(false), "Aliens"))
                (taps.last() as ItemStep.Done).name shouldBe "Aliens"
                items.item().kept(null) shouldBe ALIEN.kept(null)
            }
        }

        test("whatever I and someone else change, a tap that takes nothing back leaves nothing to undo, nor to redo") {
            var skipped = 0
            checkAll(200, Arb.long()) { seed ->
                val rnd = Random(seed)
                opened { items ->
                    repeat(3) {
                        repeat(4) { items.random(rnd) }
                        val (list, left) = items.now()
                        val hers =
                            left.map { item ->
                                if (rnd.nextBoolean()) item else item.copy(have = !item.have, updatedBy = "anna")
                            }
                        items.seed(list, hers)
                    }
                    for (tap in listOf(items.steps::undo, items.steps::redo)) {
                        var answer: ItemStep
                        do {
                            answer = tap("l1")
                            if (answer is ItemStep.Skipped) skipped++
                        } while (((answer as? ItemStep.Skipped)?.end ?: answer) is ItemStep.Done)
                        tap("l1") shouldBe ItemStep.Nothing
                    }
                    items.offered().redo shouldBe false
                }
            }
            (skipped > 50) shouldBe true
        }

        test("an edit goes back to the item as its sheet opened it, but for a field someone else changed since") {
            opened { items ->
                val ticked = LIST.copy(haveCount = 1) // and renamed, by Anna while my sheet was open
                items.seed(ticked, listOf(ALIEN.copy(name = "Alien 2", have = true, updatedBy = "anna")))
                items.save("l1", ALIEN, ItemFields("Aliens", 1980), have = true) // her tick, so no step of mine
                items.seed(ticked, listOf(items.item().copy(releaseYear = 1985, updatedBy = "anna"))) // and her year
                val back = Edit(ItemFields("Aliens", 1985), ItemFields("Alien", 1985))
                items.steps.undo("l1") shouldBe ItemStep.Done(back, "Aliens")
                items.now().list to items.item().fields shouldBe (ticked to back.after) // an edit is not counted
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
                    (tap() as ItemStep.Done).name shouldBe if (redo) "Aliens" else "Alien"
                    if (!redo) items.item().createdBy shouldBe null // Anna added it (M3.md H8)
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
        test("a tap as soon as the button is on, or the list shows my write or hers, takes back my newest change") {
            val waits =
                listOf<suspend (FakeItems) -> Unit>(
                    { items -> items.steps.offered("l1").first { it.undo } },
                    { items -> items.open("l1").first { (it as OpenList.Open).items.single().have } },
                    { items -> items.open("l1").first { (it as OpenList.Open).items.single().reReleaseYear == 2003 } },
                )
            for (wait in waits) {
                opened { items ->
                    var tap: ItemStep? = null
                    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                        wait(items)
                        tap = items.steps.undo("l1")
                    }
                    items.save("l1", ALIEN, ItemFields("Alien 1", 1979), have = true)
                    items.seed(items.now().list, listOf(items.item().copy(reReleaseYear = 2003, updatedBy = "anna")))
                    tap shouldBe ItemStep.Done(SetHave(false), "Alien 1") // the newest, noted last
                    items.steps.redo("l1") shouldBe ItemStep.Done(SetHave(true), "Alien 1")
                }
            }
        }
    })
