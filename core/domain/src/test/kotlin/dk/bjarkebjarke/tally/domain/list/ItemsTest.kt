package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.YearsError
import dk.bjarkebjarke.tally.testing.FakeItems
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant

private fun list(
    kind: ListKind = ListKind.COLLECTION,
    itemCount: Int = 0,
    haveCount: Int = 0,
    deleting: Boolean = false,
    sharedWith: String? = null,
) = TallyList("l1", kind, "L", "me", sharedWith, Instant.EPOCH, Instant.EPOCH, itemCount, haveCount, deleting)

private fun item(
    id: String = "i1",
    name: String = "Alien",
    have: Boolean = false,
    releaseYear: Int? = 1979,
    reReleaseYear: Int? = null,
) = ListItem(id, name, have, releaseYear, reReleaseYear, "me", Instant.EPOCH, Instant.EPOCH, "me")

private suspend fun FakeItems.opened() = (open("l1").first() as OpenList.Open)

/** The items repository's contract (M2-19 to M2-20.3) on [FakeItems], which the screens' tests use, not Firestore. */
class ItemsTest :
    FunSpec({
        test("open of a list the copy does not hold ends the open list") {
            runTest { FakeItems("me").open("nope").toList() shouldBe listOf(OpenList.AccessLost) }
        }

        test("open shows the list and its items") {
            runTest {
                val items = FakeItems("me")
                items.seed(list(itemCount = 1), listOf(item()))
                items.opened().items shouldBe listOf(item())
            }
        }

        // trace: M2-270.5 ITEM-08.6
        test("a tick and a Save keep an add unconfirmed, a delete drops it") {
            runTest {
                val items = FakeItems("me")
                items.seed(list(itemCount = 1), listOf(item()), unconfirmed = setOf(item().id))
                items.setHave("l1", item().id, true)
                items.opened().unconfirmed shouldBe setOf(item().id)
                items.save("l1", items.opened().items.single(), ItemFields("Aliens"), true)
                items.opened().unconfirmed shouldBe setOf(item().id)
                items.delete("l1", item().id)
                items.opened().unconfirmed shouldBe emptySet()
            }
        }

        test("a list being deleted ends the open list") {
            runTest {
                val items = FakeItems("me")
                items.seed(list(deleting = true))
                items.open("l1").toList() shouldBe listOf(OpenList.AccessLost)
            }
        }

        test("add stores a not had item under a new id, counts it and moves the list on") {
            runTest {
                val items = FakeItems("me")
                items.seed(list())
                val id = (items.add("l1", ItemFields("  Alien ", 1979)) as ItemAdd.Added).id
                val open = items.opened()
                open.list.itemCount shouldBe 1
                open.list.haveCount shouldBe 0
                (open.list.updatedAt > Instant.EPOCH) shouldBe true
                val stored = open.items.single()
                stored.id shouldBe id
                stored.name shouldBe "Alien"
                stored.have shouldBe false
                stored.releaseYear shouldBe 1979
                stored.createdBy shouldBe "me"
            }
        }

        test("two adds get two ids") {
            runTest {
                val items = FakeItems("me")
                items.seed(list())
                val a = items.add("l1", ItemFields("A")) as ItemAdd.Added
                val b = items.add("l1", ItemFields("A")) as ItemAdd.Added
                (a.id == b.id) shouldBe false
            }
        }

        test("add refuses in order: name, list, years, full; nothing is written") {
            runTest {
                val items = FakeItems("me")
                items.seed(list(ListKind.PLAIN, itemCount = CountedWrites.MAX_ITEMS))
                items.add("nope", ItemFields(" ")) shouldBe ItemAdd.InvalidName(NameError.Empty)
                items.add("nope", ItemFields("A")) shouldBe ItemAdd.Failed
                items.add("l1", ItemFields("A", 1979)) shouldBe ItemAdd.InvalidYears(YearsError.NotOnPlainList)
                items.add("l1", ItemFields("A")) shouldBe ItemAdd.ListFull
                items.opened().items shouldBe emptyList()
            }
        }

        test("add of a year out of range is refused") {
            runTest {
                val items = FakeItems("me")
                items.seed(list())
                items.add("l1", ItemFields("A", 1800)) shouldBe ItemAdd.InvalidYears(YearsError.ReleaseOutOfRange)
            }
        }

        test("save writes the changed fields, trimmed, and moves updatedAt and updatedBy") {
            runTest {
                val items = FakeItems("me")
                items.seed(list(itemCount = 1), listOf(item()))
                items.save("l1", item(), ItemFields(" Aliens ", 1986, 2003), false) shouldBe ItemSave.Saved
                val saved = items.opened().items.single()
                saved shouldBe
                    item(name = "Aliens", releaseYear = 1986, reReleaseYear = 2003).copy(updatedAt = saved.updatedAt)
                (saved.updatedAt > Instant.EPOCH) shouldBe true
            }
        }

        test("save of a cleared year removes it") {
            runTest {
                val items = FakeItems("me")
                items.seed(list(itemCount = 1), listOf(item()))
                items.save("l1", item(), ItemFields("Alien", null), false) shouldBe ItemSave.Saved
                items
                    .opened()
                    .items
                    .single()
                    .releaseYear shouldBe null
            }
        }

        test("a changed have flips it and counts it on the list, an unchanged one leaves the list alone") {
            runTest {
                val items = FakeItems("me")
                items.seed(list(itemCount = 1), listOf(item()))
                items.save("l1", item(), ItemFields("Alien", 1979), true) shouldBe ItemSave.Saved
                val ticked = items.opened()
                ticked.items.single().have shouldBe true
                ticked.list.haveCount shouldBe 1
                items.save("l1", item(have = true), ItemFields("Alien", 1979), false) shouldBe ItemSave.Saved
                items.opened().list.haveCount shouldBe 0
            }
        }

        test("a save without a flip changes the item only and leaves the list alone") {
            runTest {
                val items = FakeItems("me")
                items.seed(list(itemCount = 1), listOf(item()))
                val before = items.opened().list
                items.save("l1", item(), ItemFields("Aliens", 1986), false) shouldBe ItemSave.Saved
                val after = items.opened()
                after.items.single().name shouldBe "Aliens"
                after.list shouldBe before
            }
        }

        test("a rename with a tick lands both") {
            runTest {
                val items = FakeItems("me")
                items.seed(list(itemCount = 1), listOf(item()))
                items.save("l1", item(), ItemFields("Aliens", 1979), true) shouldBe ItemSave.Saved
                val open = items.opened()
                open.items.single().name shouldBe "Aliens"
                open.items.single().have shouldBe true
                open.list.haveCount shouldBe 1
            }
        }

        test("a field another phone changed while the sheet was open is kept") {
            runTest {
                val items = FakeItems("me")
                items.seed(list(itemCount = 1), listOf(item()))
                // the other phone renames it and sets the re-release year; this phone changes only the release year
                items.seed(list(itemCount = 1), listOf(item(name = "Aliens", reReleaseYear = 2003)))
                items.save("l1", item(), ItemFields("Alien", 1986), false) shouldBe ItemSave.Saved
                val saved = items.opened().items.single()
                saved.name shouldBe "Aliens"
                saved.releaseYear shouldBe 1986
                saved.reReleaseYear shouldBe 2003
            }
        }

        test("a flip the copy holds already is not counted again") {
            runTest {
                val items = FakeItems("me")
                items.seed(list(itemCount = 1, haveCount = 1), listOf(item(have = true)))
                items.save("l1", item(), ItemFields("Alien", 1979), true) shouldBe ItemSave.Saved
                items.opened().list.haveCount shouldBe 1
            }
        }

        test("a save that changes nothing writes nothing") {
            runTest {
                val items = FakeItems("me")
                items.seed(list(itemCount = 1), listOf(item()))
                val before = items.opened()
                items.save("l1", item(), ItemFields(" Alien ", 1979), false) shouldBe ItemSave.Saved
                items.opened() shouldBe before
            }
        }

        test("save refuses in order: name, list, years, item; nothing is written") {
            runTest {
                val items = FakeItems("me")
                items.seed(list(ListKind.PLAIN, itemCount = 1), listOf(item(releaseYear = null)))
                val before = items.opened()
                val plain = item(releaseYear = null)
                items.save("nope", plain, ItemFields(" "), false) shouldBe ItemSave.InvalidName(NameError.Empty)
                items.save("nope", plain, ItemFields("A"), false) shouldBe ItemSave.Failed
                val gone = item(id = "gone", releaseYear = null)
                items.save("l1", gone, ItemFields("A", 1979), false) shouldBe
                    ItemSave.InvalidYears(YearsError.NotOnPlainList)
                items.save("l1", gone, ItemFields("A"), false) shouldBe ItemSave.Removed
                items.opened() shouldBe before
            }
        }

        // trace: M2-128.3 SYNC-02.3
        test("a save of an item no longer there is told of as a lost change; saved and refused ones are not") {
            runTest {
                val items = FakeItems("me")
                items.seed(list(itemCount = 1), listOf(item()))
                val told = async(start = CoroutineStart.UNDISPATCHED) { items.denials.first() }
                items.save("l1", item(), ItemFields("Aliens", 1979), false) shouldBe ItemSave.Saved
                items.save("l1", item(id = "refused"), ItemFields(" "), false) shouldBe
                    ItemSave.InvalidName(NameError.Empty)
                items.save("nope", item(id = "failed"), ItemFields("A"), false) shouldBe ItemSave.Failed
                items.save("l1", item(id = "gone"), ItemFields("A"), false) shouldBe ItemSave.Removed
                told.await() shouldBe ItemDenial("l1", "gone", DeniedWrite.ItemRemoved)
            }
        }

        test("access lost ends the open list and refuses a write") {
            runTest {
                val items = FakeItems("me")
                items.seed(list(itemCount = 1), listOf(item()))
                items.opened().items shouldBe listOf(item())
                items.seed(list(itemCount = 1, deleting = true), listOf(item()))
                items.open("l1").toList() shouldBe listOf(OpenList.AccessLost)
                items.save("l1", item(), ItemFields("B", 1979), false) shouldBe ItemSave.Failed
                items.add("l1", ItemFields("B")) shouldBe ItemAdd.Failed
            }
        }

        test("the full list refuses an add and still takes a save") {
            runTest {
                val items = FakeItems("me")
                items.seed(list(itemCount = CountedWrites.MAX_ITEMS), listOf(item()))
                items.add("l1", ItemFields("B")) shouldBe ItemAdd.ListFull
                items.save("l1", item(), ItemFields("B", 1979), false) shouldBe ItemSave.Saved
            }
        }

        test("setHave counts a flip, sends nothing for a have the copy holds, and answers removed or failed") {
            runTest {
                val items = FakeItems("me")
                items.seed(list(itemCount = 1), listOf(item()))
                items.setHave("l1", "i1", true) shouldBe ItemTick.Queued
                items.opened().list.haveCount shouldBe 1
                val ticked = items.opened()
                items.setHave("l1", "i1", true) shouldBe ItemTick.Queued
                items.opened() shouldBe ticked
                items.setHave("l1", "gone", true) shouldBe ItemTick.Removed
                items.setHave("nope", "i1", true) shouldBe ItemTick.Failed
                items.setHave("l1", "i1", false) shouldBe ItemTick.Queued
                items.opened().list.haveCount shouldBe 0
                items.opened().items.map { it.have } shouldBe listOf(false)
            }
        }

        test("delete counts and answers the item as the copy held it") {
            runTest {
                val items = FakeItems("me")
                items.seed(list(itemCount = 1, haveCount = 1), listOf(item(have = true)))
                val deleted = (items.delete("l1", "i1") as ItemDelete.Deleted).item
                deleted shouldBe item(have = true)
                items.opened().list.itemCount shouldBe 0
                items.opened().list.haveCount shouldBe 0
                items.delete("l1", "i1") shouldBe ItemDelete.Removed
                items.delete("nope", "i1") shouldBe ItemDelete.Failed
            }
        }

        test("delete of an item that is not had leaves haveCount as it is") {
            runTest {
                val items = FakeItems("me")
                items.seed(list(itemCount = 2, haveCount = 1), listOf(item(have = true), item(id = "i2")))
                (items.delete("l1", "i2") as ItemDelete.Deleted).item shouldBe item(id = "i2")
                (items.opened().list.itemCount to items.opened().list.haveCount) shouldBe (1 to 1)
            }
        }

        // trace: M2-20.3 ITEM-03.1
        test("undo restores the deleted item as it was and counts it, once") {
            runTest {
                val items = FakeItems("me")
                items.seed(list(itemCount = 1, haveCount = 1), listOf(item(have = true, reReleaseYear = 1992)))
                val deleted = (items.delete("l1", "i1") as ItemDelete.Deleted).item
                items.undo("l1", deleted) shouldBe ItemUndo.Queued
                val back = items.opened()
                back.items.single() shouldBe deleted.copy(updatedAt = back.list.updatedAt)
                back.items.single().updatedAt shouldNotBe deleted.updatedAt
                (back.list.itemCount to back.list.haveCount) shouldBe (1 to 1)
                items.undo("l1", deleted) shouldBe ItemUndo.Queued // the copy holds it again: nothing more
                items.opened() shouldBe back
            }
        }

        test("undo of an item not had leaves haveCount as it is") {
            runTest {
                val items = FakeItems("me")
                items.seed(list(itemCount = 2, haveCount = 1), listOf(item(have = true), item(id = "i2")))
                val deleted = (items.delete("l1", "i2") as ItemDelete.Deleted).item
                items.undo("l1", deleted) shouldBe ItemUndo.Queued
                (items.opened().list.itemCount to items.opened().list.haveCount) shouldBe (2 to 1)
            }
        }

        test("undo refuses a full list, a list not in the copy and a list being deleted, and sends nothing") {
            runTest {
                val items = FakeItems("me")
                items.seed(list(itemCount = CountedWrites.MAX_ITEMS))
                val full = items.opened()
                items.undo("l1", item()) shouldBe ItemUndo.ListFull
                items.opened() shouldBe full
                items.undo("nope", item()) shouldBe ItemUndo.Failed
                items.seed(list())
                items.undo("l1", item(id = "")) shouldBe ItemUndo.Failed // no id to create it under
                items.opened().items shouldBe emptyList()
                items.seed(list(deleting = true))
                items.undo("l1", item()) shouldBe ItemUndo.Failed
            }
        }

        test("undo brings another adder back only as UndoAdder says: on a shared list, not on a private one") {
            runTest {
                val items = FakeItems("me")
                val bobs = item().copy(createdBy = "bob", updatedBy = "bob")
                for ((shared, adder) in listOf("home" to "bob", null to null)) {
                    items.seed(list(sharedWith = shared))
                    items.undo("l1", bobs) shouldBe ItemUndo.Queued
                    val back = items.opened().items.single()
                    (back.createdBy to back.updatedBy) shouldBe (adder to "me")
                }
            }
        }

        // trace: M2-20.2.1
        test("a denial the fake is given reaches every collector of denials, in order (the screens' tests, M2-33)") {
            runTest {
                val items = FakeItems("me")
                val told =
                    listOf(
                        ItemDenial("l1", "i1", DeniedWrite.ItemRemoved),
                        ItemDenial("l1", "i2", DeniedWrite.ListFull),
                        ItemDenial("l1", "i3", DeniedWrite.AccessLost),
                    )
                val got = List(2) { async(start = CoroutineStart.UNDISPATCHED) { items.denials.take(3).toList() } }
                told.forEach { items.denials.tryEmit(it) shouldBe true }
                got.map { it.await() } shouldBe listOf(told, told)
            }
        }

        // trace: M2-213.4.1
        test("a denial carries what to do once its message was shown, outside its equality") {
            var shown = 0
            val denial = ItemDenial("l1", "i1", DeniedWrite.ItemRemoved) { shown++ }
            denial shouldBe ItemDenial("l1", "i1", DeniedWrite.ItemRemoved)
            denial.onShown()
            shown shouldBe 1
        }

        // trace: M2-213.4
        test("so does the denial of an Undo, which names the step") {
            var shown = 0
            val step = RefusedStep("Alien", redo = false)
            val denial = ItemDenial("l1", "i1", DeniedWrite.Stale, step) { shown++ }
            denial shouldBe ItemDenial("l1", "i1", DeniedWrite.Stale, step)
            denial.onShown()
            shown shouldBe 1
        }

        // trace: M2-213.4
        test("and the denial of a change that the phone has no room for") {
            var shown = 0
            val denial = ItemDenial.noRoom("l1", "i1") { shown++ }
            denial shouldBe ItemDenial.noRoom("l1", "i1")
            denial.onShown()
            shown shouldBe 1
        }

        // trace: M2-372.2
        test("a new list, a rename or a list's delete that the phone has no room for is of the list itself") {
            val denial = ItemDenial.noRoom("l1", null)
            denial shouldBe ItemDenial("l1", null, DeniedWrite.Rejected, noRoom = true)
            denial shouldNotBe ItemDenial("l1", null, DeniedWrite.Rejected)
        }

        test("denials are hot: one given while nobody collects is not kept for a later collector") {
            runTest {
                val items = FakeItems("me")
                items.denials.tryEmit(ItemDenial("l1", "i1", DeniedWrite.ItemRemoved)) shouldBe true
                withTimeoutOrNull(1_000) { items.denials.first() } shouldBe null
            }
        }

        // S1-02: as Firestore's ItemCommits, a burst past the buffer never fails an emit and keeps the newest
        test("a burst of denials a busy collector has not taken is all accepted, and the newest 16 are kept") {
            runTest {
                val items = FakeItems("me")
                val got = mutableListOf<ItemDenial>()
                val busy = CompletableDeferred<Unit>()
                val collector =
                    launch(start = CoroutineStart.UNDISPATCHED) {
                        items.denials.collect {
                            busy.await()
                            got += it
                        }
                    }
                val burst = (1..20).map { ItemDenial("l1", "i$it", DeniedWrite.ItemRemoved) }
                burst.map { items.denials.tryEmit(it) } shouldBe List(20) { true }
                busy.complete(Unit)
                testScheduler.advanceUntilIdle()
                collector.cancel()
                got shouldBe burst.takeLast(16)
            }
        }

        // trace: M2-80.2 LIST-01.8
        test("a list with a newer schemaVersion refuses add, save, tick, delete and undo, one each, unchanged") {
            runTest {
                val newer = list(itemCount = 1).copy(schemaVersion = ListSchema.KNOWN_VERSION + 1L)
                val items = FakeItems("me")
                items.seed(newer, listOf(item()))
                items.add("l1", ItemFields("Blade Runner")) shouldBe ItemAdd.ReadOnly
                items.save("l1", item(), ItemFields("Other"), true) shouldBe ItemSave.ReadOnly
                items.setHave("l1", "i1", true) shouldBe ItemTick.ReadOnly
                items.delete("l1", "i1") shouldBe ItemDelete.ReadOnly
                items.undo("l1", item(id = "gone")) shouldBe ItemUndo.ReadOnly
                items.opened() shouldBe OpenList.Open(newer, listOf(item()))
            }
        }

        // trace: M2-80.2 LIST-01.8
        test("a list at the known, an older or no schemaVersion keeps every item write, none is refused") {
            for (version in listOf(ListSchema.KNOWN_VERSION.toLong(), ListSchema.KNOWN_VERSION - 1L, null)) {
                runTest {
                    val items = FakeItems("me")
                    items.seed(list(itemCount = 1).copy(schemaVersion = version), listOf(item()))
                    items.add("l1", ItemFields("Blade Runner")) shouldBe ItemAdd.Added("item1")
                    items.save("l1", item(), ItemFields("Other"), false) shouldBe ItemSave.Saved
                    items.setHave("l1", "i1", true) shouldBe ItemTick.Queued
                    (items.delete("l1", "i1") is ItemDelete.Deleted) shouldBe true
                    items.undo("l1", item()) shouldBe ItemUndo.Queued
                }
            }
        }
    })
