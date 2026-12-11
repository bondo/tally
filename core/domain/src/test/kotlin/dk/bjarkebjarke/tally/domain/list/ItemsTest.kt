package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.YearsError
import dk.bjarkebjarke.tally.testing.FakeItems
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import java.time.Instant

private fun list(
    kind: ListKind = ListKind.COLLECTION,
    deleting: Boolean = false,
) = TallyList("l", kind, "Films", "me", null, Instant.EPOCH, Instant.EPOCH, 0, 0, deleting)

private suspend fun FakeItems.read() = open("l").first() as OpenList.Open

/** The items repository's contract (M2-19, M2-19.1) on [FakeItems], which the screens' tests use for Firestore. */
class ItemsTest :
    FunSpec({
        test("an add stores the trimmed name, not had, by me, and counts it") {
            val items = FakeItems("me").apply { seed(list()) }
            val id = (items.add("l", ItemFields(" Dune ", 1984)) as ItemAdd.Added).id
            val read = items.read()
            read.items.map { listOf(it.id, it.name, it.have, it.releaseYear, it.createdBy) } shouldBe
                listOf(listOf(id, "Dune", false, 1984, "me"))
            listOf(read.list.itemCount, read.list.haveCount) shouldBe listOf(1, 0)
        }

        test("a save writes the changed fields, and a tick in it moves haveCount; an edit alone leaves the list") {
            val items = FakeItems("you").apply { seed(list()) }
            items.add("l", ItemFields("Dune", 1984, 2021))
            val before = items.read()
            val opened = before.items.single()
            items.save("l", opened, ItemFields(" Dune Part One ", reReleaseYear = 2021), false) shouldBe ItemSave.Saved
            val edited = items.read()
            edited.list shouldBe before.list
            val item = edited.items.single()
            listOf(item.name, item.releaseYear, item.reReleaseYear, item.have) shouldBe
                listOf("Dune Part One", null, 2021, false)
            (item.updatedAt > opened.updatedAt) shouldBe true
            items.save("l", item, ItemFields("Dune", reReleaseYear = 2021), true) shouldBe ItemSave.Saved
            val ticked = items.read()
            listOf(ticked.items.single().name, ticked.items.single().have) shouldBe listOf("Dune", true)
            listOf(ticked.list.itemCount, ticked.list.haveCount) shouldBe listOf(1, 1)
            items.save("l", ticked.items.single(), ItemFields("Dune", reReleaseYear = 2021), true) shouldBe
                ItemSave.Saved
            items.read() shouldBe ticked // a Save that changes nothing writes nothing
        }

        test("a field another phone changed while the sheet was open is kept unless the save changes it") {
            val items = FakeItems("me").apply { seed(list()) }
            items.add("l", ItemFields("Dune"))
            val opened = items.read().items.single()
            items.save("l", opened, ItemFields("Dune", 1984), true) // another phone's year and tick
            items.save("l", opened, ItemFields("Dune Part One"), false) shouldBe ItemSave.Saved
            val read = items.read()
            listOf(read.items.single().name, read.items.single().releaseYear, read.items.single().have) shouldBe
                listOf("Dune Part One", 1984, true)
            read.list.haveCount shouldBe 1
        }

        test("a save checks the name, then the list, the years and the item, and changes nothing when refused") {
            val items = FakeItems("me").apply { seed(list(ListKind.PLAIN)) }
            items.add("l", ItemFields("Milk"))
            val before = items.read()
            val milk = before.items.single()
            val gone = milk.copy(id = "gone")
            items.save("nope", milk, ItemFields(" "), true) shouldBe ItemSave.InvalidName(NameError.Empty)
            items.save("nope", milk, ItemFields("Milk", 2000), true) shouldBe ItemSave.Failed
            items.save("l", gone, ItemFields("Milk", 2000), true) shouldBe
                ItemSave.InvalidYears(YearsError.NotOnPlainList)
            items.save("l", gone, ItemFields("Milk"), true) shouldBe ItemSave.Removed
            items.read() shouldBe before
        }

        test("a list being deleted or not there is access lost, and the open list ends there") {
            val items = FakeItems("me").apply { seed(list(deleting = true)) }
            items.open("l").toList() shouldBe listOf(OpenList.AccessLost)
            items.open("nope").toList() shouldBe listOf(OpenList.AccessLost)
            items.add("l", ItemFields("Dune")) shouldBe ItemAdd.Failed
            val item = ListItem("i", "Dune", false, null, null, "me", Instant.EPOCH, Instant.EPOCH, "me")
            items.save("l", item, ItemFields("Dune"), true) shouldBe ItemSave.Failed
        }

        test("an add to a full list is refused") {
            val items = FakeItems("me").apply { seed(list().copy(itemCount = CountedWrites.MAX_ITEMS)) }
            items.add("l", ItemFields("Dune")) shouldBe ItemAdd.ListFull
        }
    })
