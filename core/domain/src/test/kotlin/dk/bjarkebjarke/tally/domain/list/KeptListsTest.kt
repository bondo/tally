package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.ItemChange.Create
import dk.bjarkebjarke.tally.domain.list.ItemChange.Delete
import dk.bjarkebjarke.tally.domain.list.ItemChange.Edit
import dk.bjarkebjarke.tally.domain.list.ItemChange.SetHave
import dk.bjarkebjarke.tally.domain.list.ItemField.Name
import dk.bjarkebjarke.tally.domain.list.ItemField.ReReleaseYear
import dk.bjarkebjarke.tally.domain.list.ItemField.ReleaseYear
import dk.bjarkebjarke.tally.domain.list.ListDenial.Dropped
import dk.bjarkebjarke.tally.domain.list.ListDenial.Held
import dk.bjarkebjarke.tally.domain.list.ListDenial.Lost
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.time.Instant

// trace: M2-128.4.2.2 SYNC-01.2 SYNC-02.6
// trace: M2-128.4.2.2.1
// trace: M2-128.4.2 SYNC-02.6

internal fun keptItem(
    id: String,
    name: String = id,
    have: Boolean = false,
) = ListItem(id, name, have, null, null, "ann", Instant.EPOCH, Instant.EPOCH, "ann")

internal fun keptOpen(
    items: Collection<ListItem>,
    name: String = "Food",
    count: Int = items.size,
) = OpenList.Open(
    TallyList("l", ListKind.PLAIN, name, "ann", null, Instant.EPOCH, Instant.EPOCH, count, items.count { it.have }),
    items.toList(),
)

private val MILK = keptItem("milk")
private val EGGS = keptItem("eggs")
private val TICKED = MILK.copy(have = true)
private val OAT = MILK.copy(name = "Oat milk")

/** One open list, "l", as its screen and its writes use [KeptLists]. */
private class KeptScreen {
    val lists = KeptLists()
    var create: ListDenial? = null
    var waiting = emptySet<String>()
    private var state: OpenList = OpenList.Loading

    val shown get() = (lists.shown("l", create, state) as OpenList.Open).items

    /** The copy has the list with [items]; or only them, when it has no [list]. */
    fun copy(
        vararg items: ListItem,
        list: Boolean = true,
        synced: Boolean = false,
        name: String = "Food",
        unconfirmed: Set<String> = emptySet(),
    ): OpenList {
        val now = if (list) keptOpen(items.toList(), name).copy(unconfirmed = unconfirmed) else OpenList.Loading
        return seen(now, items.toList(), synced, unconfirmed)
    }

    fun seen(
        now: OpenList,
        items: List<ListItem> = emptyList(),
        synced: Boolean = false,
        unconfirmed: Set<String> = emptySet(),
    ): OpenList {
        state = now
        lists.seen("l", ListCopy(now, items, synced, unconfirmed), create, waiting::contains)
        return lists.shown("l", create, now)
    }

    /** [items] are shown, then the list and all of them are refused. */
    fun refused(vararg items: ListItem) {
        copy(*items)
        create = Held
        copy(list = false)
    }
}

/** What an open list shows of a refused new list and its items, till they are sent again. */
class KeptListsTest :
    FunSpec({
        // trace: M2-128.4.2.2.3 LIST-03.1
        test("a refused list and its items stay as they were shown, counted for the cap, whatever leaves the copy") {
            val screen = KeptScreen()
            screen.copy(MILK, EGGS)
            screen.lists.kept.value shouldBe emptyMap()
            screen.create = Held
            screen.copy(EGGS, list = false) shouldBe keptOpen(listOf(EGGS, MILK))
            screen.copy(list = false)
            screen.seen(OpenList.AccessLost) shouldBe keptOpen(listOf(EGGS, MILK))
            screen.lists.shown("l", null, OpenList.Loading) shouldBe keptOpen(listOf(EGGS, MILK)) // opened again
            screen.copy(keptItem("ale"), list = false) // added while the copy has no list
            val films = screen.copy(name = "Films") // sent again, renamed and still empty
            films shouldBe keptOpen(listOf(keptItem("ale"), EGGS, MILK), "Films")
            screen.lists.kept.value shouldBe mapOf("l" to films)
        }

        test("a list never refused, lost or deleted here keeps nothing") {
            val screen = KeptScreen()
            screen.copy(MILK, EGGS)
            screen.waiting = setOf("eggs") // refused on its own
            screen.copy(MILK) shouldBe keptOpen(listOf(MILK))
            screen.seen(OpenList.AccessLost) shouldBe OpenList.AccessLost
            for (end in listOf(Lost to OpenList.NeverSaved, Dropped to OpenList.AccessLost)) {
                screen.create = null
                screen.refused(MILK)
                screen.create = end.first
                screen.seen(OpenList.AccessLost) shouldBe end.second
                screen.lists.kept.value shouldBe emptyMap()
            }
            screen.create = null
            screen.refused(MILK)
            screen.lists.gone("l")
            screen.lists.kept.value shouldBe emptyMap()
            screen.lists.shown("l", null, OpenList.Loading) shouldBe OpenList.Loading
        }

        test("a refused list opened only now shows what the copy has, and does not end while it has none") {
            val screen = KeptScreen()
            screen.create = Held
            screen.seen(OpenList.AccessLost) shouldBe OpenList.Loading
            screen.copy(MILK) shouldBe keptOpen(listOf(MILK))
        }

        test("let in, an item stays while it waits, then till the copy has it or the server's items are read since") {
            val screen = KeptScreen()
            screen.refused(MILK, EGGS)
            screen.create = null
            screen.copy() // from the phone alone
            screen.waiting = setOf("milk", "eggs")
            screen.copy(synced = true)
            screen.waiting = setOf("eggs") // milk was found on the server
            screen.copy(synced = true) // the same read, told of again
            screen.shown shouldBe listOf(MILK, EGGS)
            screen.copy(EGGS, synced = true) shouldBe keptOpen(listOf(EGGS)) // and deleted there
            screen.copy(synced = true) shouldBe keptOpen(listOf(EGGS)) // refused, and to be sent again
            screen.waiting = emptySet()
            screen.copy(synced = true) shouldBe keptOpen(listOf(EGGS)) // found, but not read since
            screen.copy(EGGS)
            screen.lists.kept.value.keys shouldBe setOf("l")
            screen.copy(EGGS, synced = true)
            screen.lists.kept.value shouldBe emptyMap() // the copy has it all
        }

        // trace: M2-128.4.2.2.2 ITEM-04.1
        test("what an open change here set wins over the copy, each field for itself, till it landed") {
            val screen = KeptScreen()
            screen.copy(MILK)
            screen.lists.changed("l", 2, SetHave("milk", true), TICKED)
            screen.refused(TICKED)
            screen.create = null
            screen.copy(OAT, synced = true) // renamed elsewhere; its add was sent again behind the tick
            screen.shown shouldBe listOf(OAT.copy(have = true))
            screen.lists.settled("l", 2, landed = true)
            screen.shown shouldBe listOf(OAT.copy(have = true))
            screen.copy(MILK, synced = true) shouldBe keptOpen(listOf(MILK)) // unticked elsewhere since
            screen.lists.kept.value shouldBe emptyMap()
        }

        test("a change the server has already shows what the copy has, as others may have changed the item since") {
            val screen = KeptScreen()
            val theirs = OAT.copy(have = true)
            screen.copy()
            screen.lists.changed("l", 1, Create("milk", false), MILK) // it lands, unseen
            screen.create = Held
            screen.copy(list = false)
            screen.copy(theirs, synced = true)
            screen.create = null // found
            screen.copy(theirs, synced = true) shouldBe keptOpen(listOf(MILK))
            screen.lists.settled("l", 1, landed = false)
            screen.shown shouldBe listOf(theirs)
            screen.lists.changed("l", 2, Delete("milk"), theirs)
            screen.lists.settled("l", 2, landed = false) // gone there, and the copy is older
            screen.shown shouldBe emptyList()
        }

        test("an item with an open change stays when the list is read before its items, but not once that is lost") {
            val screen = KeptScreen()
            val eggs = EGGS.copy(have = true)
            screen.copy(MILK, EGGS)
            screen.lists.changed("l", 2, SetHave("milk", true), TICKED)
            screen.lists.changed("l", 3, SetHave("eggs", true), eggs)
            screen.refused(TICKED, eggs)
            screen.create = null
            screen.copy(synced = true) shouldBe keptOpen(listOf(TICKED, eggs))
            screen.copy(MILK, EGGS, synced = true) shouldBe keptOpen(listOf(TICKED, eggs))
            screen.copy(synced = true)
            screen.lists.settled("l", 3, landed = true) // so it is on the server
            screen.copy(synced = true) // the same read, told of again
            screen.lists.changed("l", 4, SetHave("milk", false), MILK)
            screen.lists.settled("l", 2, landed = false) // 4 says it, wherever milk is
            screen.lists.lost("l", 4, SetHave("milk", false)) // removed there
            screen.shown shouldBe listOf(eggs)
            screen.lists.changed("l", 5, Create("ale", false), keptItem("ale"))
            screen.copy(EGGS, synced = true)
            screen.lists.settled("l", 5, landed = false) // found
            screen.shown shouldBe listOf(EGGS, keptItem("ale"))
        }

        // trace: M2-128.4.2.2.4
        test("an item whose add landed leaves when it is removed elsewhere, also while its list counts as refused") {
            val screen = KeptScreen()
            screen.refused(MILK)
            screen.lists.changed("l", 1, Create("eggs", false), EGGS)
            screen.copy(synced = true) shouldBe keptOpen(listOf(MILK, EGGS))
            screen.lists.settled("l", 1, landed = true) // the list had landed too, its answer was lost
            screen.copy(EGGS, synced = true) shouldBe keptOpen(listOf(EGGS, MILK))
            screen.copy(synced = false) shouldBe keptOpen(listOf(EGGS, MILK))
            screen.copy(synced = true) shouldBe keptOpen(listOf(MILK))
            screen.create = null
            screen.waiting = setOf("milk")
            screen.copy(synced = true) shouldBe keptOpen(listOf(MILK)) // the list was found
        }

        test("a list refused while its screen does not listen is kept, and shown at once") {
            val screen = KeptScreen()
            screen.copy(MILK, EGGS)
            screen.lists.changed("l", 2, SetHave("milk", true), TICKED)
            listOf("l", "m").forEach(screen.lists::refused)
            screen.lists.kept.value shouldBe mapOf("l" to keptOpen(listOf(TICKED, EGGS)))
            screen.waiting = setOf("eggs") // let in, and milk is found
            screen.copy(MILK, synced = true) shouldBe keptOpen(listOf(TICKED, EGGS))
        }

        test("a lost change is undone on the screen, unless changed since; one of an item not there is none") {
            val screen = KeptScreen()
            val lists = screen.lists
            val name = Edit("milk", setOf(Name, ReleaseYear, ReReleaseYear))
            val years = OAT.copy(releaseYear = 1999, reReleaseYear = 2001)
            screen.refused(MILK)
            lists.changed("l", 2, SetHave("milk", true), TICKED)
            lists.changed("l", 3, name, OAT)
            lists.changed("l", 4, name, years)
            lists.changed("l", 5, SetHave("eggs", true), EGGS)
            lists.changed("m", 6, SetHave("milk", false), MILK)
            screen.create = null
            screen.copy(MILK)
            lists.lost("l", 3, name)
            screen.shown shouldBe listOf(years.copy(have = true))
            lists.lost("l", 2, SetHave("milk", true))
            screen.shown shouldBe listOf(years)
            lists.lost("l", 4, name)
            screen.shown shouldBe listOf(MILK)
        }

        // trace: M2-128.4.2.2.2 ITEM-03.1
        test("an item removed here does not come back, but by a lost removal or another phone") {
            val screen = KeptScreen()
            val lists = screen.lists
            screen.refused(MILK, EGGS)
            screen.create = null
            lists.changed("l", 5, Delete("milk"), MILK)
            screen.shown shouldBe listOf(EGGS)
            screen.copy(MILK, EGGS, synced = true) // found on the server
            screen.shown shouldBe listOf(EGGS)
            screen.copy(EGGS, synced = true) // the removal is queued, not landed: the list is still kept
            screen.copy(MILK, EGGS, synced = true)
            screen.shown shouldBe listOf(EGGS)
            lists.lost("l", 5, Delete("milk"))
            screen.shown shouldBe listOf(MILK, EGGS)
            lists.changed("l", 6, Delete("milk"), MILK)
            screen.copy(EGGS)
            lists.settled("l", 6, landed = true)
            screen.copy(EGGS, MILK) shouldBe keptOpen(listOf(EGGS, MILK)) // restored elsewhere
            screen.copy(EGGS) shouldBe keptOpen(listOf(EGGS))
        }

        // trace: M2-128.4.2.2.2 ITEM-04.1 ITEM-03.1
        test("an item brought back shows as it was, also while its first add is sent again behind the Undo") {
            val screen = KeptScreen()
            val lists = screen.lists
            screen.copy()
            lists.changed("l", 1, Create("milk", false), MILK)
            screen.copy(synced = true) // read before the add was in it
            screen.create = Held
            screen.copy(list = false) shouldBe keptOpen(listOf(MILK))
            lists.changed("l", 2, SetHave("milk", true), TICKED)
            lists.changed("l", 3, Delete("milk"), TICKED)
            lists.changed("l", 4, Create("milk", true), TICKED)
            screen.shown shouldBe listOf(TICKED)
            screen.create = null
            listOf(2L, 3L, 4L).forEach { lists.settled("l", it, landed = true) }
            screen.copy(synced = true) shouldBe keptOpen(listOf(TICKED))
            screen.copy(MILK, synced = true) shouldBe keptOpen(listOf(TICKED))
            lists.lost("l", 1, Create("milk", false)) // created again since
            screen.copy(synced = false) shouldBe keptOpen(listOf(TICKED))
        }

        // trace: M2-128.4.2.2.5
        test("an add and a Save made while the list is refused show at once, and count for the cap") {
            val screen = KeptScreen()
            screen.refused(MILK)
            screen.lists.changed("l", 1, Create("eggs", false), EGGS)
            screen.lists.changed("l", 2, Edit("milk", setOf(Name)), OAT)
            screen.lists.changed("l", 3, SetHave("milk", true), TICKED)
            val kept = keptOpen(listOf(OAT.copy(have = true), EGGS))
            screen.lists.kept.value shouldBe mapOf("l" to kept)
            screen.copy() shouldBe kept // sent again, and still empty
            val empty = keptOpen(emptyList(), "Films").list
            screen.lists.plannedOn("l", null) shouldBe kept.list
            screen.lists.plannedOn("l", empty) shouldBe empty.copy(itemCount = 2)
            screen.lists.plannedOn("other", empty) shouldBe empty
        }

        // trace: M2-128.4.2.2.6
        test("a flip the copy has already takes back an open one, and shows once it is only numbered") {
            val screen = KeptScreen()
            screen.refused(MILK)
            screen.lists.changed("l", 2, SetHave("milk", true), TICKED)
            screen.create = null
            screen.copy(MILK) shouldBe keptOpen(listOf(TICKED)) // the add landed, the tick is held
            screen.lists.changed("l", 3, SetHave("milk", false), MILK)
            screen.lists.settled("l", 3, landed = false)
            screen.shown shouldBe listOf(MILK)
            screen.lists.settled("l", 2, landed = false) // dropped, as 3 says it
            screen.shown shouldBe listOf(MILK)
        }

        test("an item whose last add is lost leaves, also when the copy still has it for a moment") {
            val screen = KeptScreen()
            screen.refused(MILK, EGGS)
            screen.lists.changed("l", 1, Create("milk", false), MILK)
            screen.lists.changed("l", 2, SetHave("milk", true), TICKED) // its tick goes with it
            screen.lists.lost("l", 1, Create("milk", false))
            screen.shown shouldBe listOf(EGGS)
            screen.copy(MILK, list = false)
            screen.copy(list = false) shouldBe keptOpen(listOf(EGGS))
        }

        // trace: M2-128.4.2.2.2 LIST-03.1
        test("a refused list that is renamed shows its new name till the copy has the list again") {
            val screen = KeptScreen()
            screen.lists.renamed("l", "Films") // not open
            screen.refused(MILK)
            screen.lists.renamed("l", "Films")
            screen.copy(list = false) shouldBe keptOpen(listOf(MILK), "Films")
            screen.create = null
            screen.copy(name = "Series") shouldBe keptOpen(listOf(MILK), "Series")
        }

        // trace: M2-128.4.2.2.2 ITEM-08.2
        // trace: M2-270.5
        test("an item whose add the server has not confirmed says so, till the copy has it with the server's time") {
            val screen = KeptScreen()
            val unconfirmed = {
                screen.lists.kept.value["l"]
                    ?.unconfirmed
            }
            screen.copy(MILK, EGGS, unconfirmed = setOf("milk", "eggs"))
            screen.create = Held
            screen.copy(EGGS, list = false, unconfirmed = setOf("eggs"))
            unconfirmed() shouldBe setOf("milk", "eggs")
            screen.lists.changed("l", 1, Create("ale", false), keptItem("ale"), unconfirmed = true)
            screen.lists.changed("l", 2, SetHave("milk", true), TICKED)
            unconfirmed() shouldBe setOf("milk", "eggs", "ale")
            screen.lists.changed("l", 3, Delete("eggs"), EGGS)
            screen.lists.changed("l", 4, Delete("milk"), TICKED)
            screen.lists.changed("l", 5, Create("milk", true), TICKED) // with the time the server gave it before
            unconfirmed() shouldBe setOf("ale")
            screen.create = null
            screen.copy(keptItem("ale"), unconfirmed = setOf("ale"))
            unconfirmed() shouldBe setOf("ale")
            screen.copy(keptItem("ale"))
            unconfirmed() shouldBe emptySet()
        }
    })
