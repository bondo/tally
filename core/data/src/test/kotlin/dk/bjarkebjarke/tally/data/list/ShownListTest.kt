package dk.bjarkebjarke.tally.data.list

import dk.bjarkebjarke.tally.domain.list.ListDenial.Dropped
import dk.bjarkebjarke.tally.domain.list.ListDenial.Held
import dk.bjarkebjarke.tally.domain.list.ListDenial.Lost
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.TallyList
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.Instant

// trace: M2-128.4.2

/** What a new list that is open shows, also while the server refused it and it is sent again. */
class ShownListTest {
    private val shown = ShownList()
    private val food = open("Food", "1 Milk", "2 Eggs")

    private fun open(
        name: String,
        vararg items: String,
    ) = OpenList.Open(
        TallyList("l", ListKind.PLAIN, name, "ann", null, Instant.EPOCH, Instant.EPOCH, 0, 0),
        items.map {
            ListItem(it.substringBefore(' '), it, false, null, null, "ann", Instant.EPOCH, Instant.EPOCH, "ann")
        },
    )

    @Test
    fun `while a refused list is not in the copy, or gone from the server, it stays as it was shown`() {
        assertEquals(food, shown.next(null, food))
        assertEquals(food, shown.next(Held, OpenList.Loading))
        assertEquals(food, shown.next(Held, OpenList.AccessLost))
    }

    @Test
    fun `the items refused with the list stay on it, whatever left the copy first`() {
        shown.next(null, food)
        assertEquals(names("1 Milk", "2 Eggs"), names(shown.next(Held, open("Food", "2 Eggs"))))
        assertEquals(food, shown.next(Held, open("Food")))
    }

    @Test
    fun `what the user does meanwhile shows, an item on both sides once and as it is now`() {
        shown.next(null, food)
        val now = shown.next(Held, open("Films", "2 Ale", "3 Beer"))
        assertEquals("Films", (now as OpenList.Open).list.name)
        assertEquals(names("1 Milk", "2 Ale", "3 Beer"), names(now))
        assertEquals(names("1 Milk", "2 Eggs"), names(shown.next(Held, open("Films")))) // Beer deleted again
    }

    @Test
    fun `a refused list opened only now shows what the copy has, and does not end while it has none`() {
        assertEquals(OpenList.Loading, shown.next(Held, OpenList.AccessLost))
        assertEquals(food, shown.next(Held, food))
        assertEquals(OpenList.Loading, shown.next(Held, OpenList.Loading))
    }

    @Test
    fun `a list never refused, or refused no more, shows its copy as it is`() {
        shown.next(null, food)
        assertEquals(open("Food"), shown.next(null, open("Food")))
        assertEquals(OpenList.Loading, shown.next(null, OpenList.Loading))
        assertEquals(OpenList.AccessLost, shown.next(null, OpenList.AccessLost))
        assertEquals(OpenList.AccessLost, shown.next(Dropped, OpenList.AccessLost))
    }

    @Test
    fun `given back, what was refused stays till the copy has it again or the server answered`() {
        shown.next(null, food)
        shown.next(Held, open("Food"))
        assertEquals(food, shown.next(null, open("Food"))) // not sent again yet
        assertEquals(names("1 Milk", "2 Eggs"), names(shown.next(null, open("Food", "1 Milk"))))
        assertEquals(names("2 Eggs"), names(shown.next(null, open("Food")))) // Milk deleted here
        assertEquals(open("Food"), shown.next(null, open("Food"), synced = true))
        assertEquals(open("Food"), shown.next(null, open("Food")))
        shown.next(Held, open("Food"))
        assertEquals(OpenList.AccessLost, shown.next(null, OpenList.AccessLost))
    }

    @Test
    fun `only a list refused for good ends as never saved`() {
        shown.next(null, food)
        assertEquals(OpenList.NeverSaved, shown.next(Lost, food))
        assertEquals(OpenList.NeverSaved, lostState(Lost))
        listOf(null, Held, Dropped).forEach { assertEquals(OpenList.AccessLost, lostState(it)) }
    }

    private fun names(vararg names: String) = names.toSet()

    private fun names(list: OpenList) = (list as OpenList.Open).items.map { it.name }.toSet()
}
