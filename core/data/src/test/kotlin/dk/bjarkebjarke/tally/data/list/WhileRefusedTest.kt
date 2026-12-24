package dk.bjarkebjarke.tally.data.list

import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.TallyList
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.Instant

// trace: M2-128.4.2

/** What a new list that is open shows while the server refused it and it is sent again. */
class WhileRefusedTest {
    private fun open(
        name: String,
        vararg items: String,
    ) = OpenList.Open(
        TallyList("l", ListKind.PLAIN, name, "ann", null, Instant.EPOCH, Instant.EPOCH, 0, 0),
        items.map {
            ListItem(
                it.substringBefore(' '),
                it,
                false,
                null,
                null,
                "ann",
                Instant.EPOCH,
                Instant.EPOCH,
                "ann",
            )
        },
    )

    private val before = open("Food", "1 Milk", "2 Eggs")

    @Test
    fun `while the copy has no list, or says it is gone, the list stays as it was shown`() {
        assertEquals(before, whileRefused(before, OpenList.Loading))
        assertEquals(before, whileRefused(before, OpenList.AccessLost))
    }

    @Test
    fun `the items refused with the list stay on it`() {
        assertEquals(before, whileRefused(before, open("Food")))
        assertEquals(setOf("1 Milk", "2 Eggs"), names(whileRefused(before, open("Food", "2 Eggs"))))
    }

    @Test
    fun `what the user does meanwhile shows, an item on both sides once and as it is now`() {
        val shown = whileRefused(before, open("Films", "2 Ale", "3 Beer")) as OpenList.Open
        assertEquals("Films", shown.list.name)
        assertEquals(listOf("1 Milk", "2 Ale", "3 Beer"), shown.items.map { it.name }.sorted())
    }

    @Test
    fun `a list opened only now shows what the copy has, and does not end while it has none`() {
        assertEquals(before, whileRefused(null, before))
        assertEquals(OpenList.Loading, whileRefused(null, OpenList.Loading))
        assertEquals(OpenList.Loading, whileRefused(null, OpenList.AccessLost))
    }

    private fun names(list: OpenList) = (list as OpenList.Open).items.map { it.name }.toSet()
}
