package dk.bjarkebjarke.tally.data.list

import dk.bjarkebjarke.tally.domain.list.Drop
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ListItem
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.Instant

// trace: M2-270.5 ITEM-08.2 ITEM-08.6

/** What the app reads of a list's `sort` and its `order/hand` document, also what only a modified app writes (K14). */
class OrderDocsTest {
    private val a = "a".repeat(ID)
    private val b = "b".repeat(ID)
    private val c = "c".repeat(ID)

    /** In today's order c, b, a; [added] later than all of them. */
    private val items = listOf(item(c, 1), item(b, 2), item(a, 3))

    private fun item(
        id: String,
        second: Long,
    ) = Instant.ofEpochSecond(second).let { ListItem(id, id, false, null, null, null, it, it, null) }

    private fun sorted(
        data: Map<String, Any?>,
        shown: List<ListItem> = items,
    ) = handOrder(data).sort(shown).map { it.id }

    @Test
    fun `only HAND is My order`() {
        assertEquals(ItemOrder.HAND, itemOrder("HAND"))
        for (other in listOf(null, "KIND", "hand", "", "NEWEST", true, 1L, listOf("HAND"))) {
            assertEquals(ItemOrder.KIND, itemOrder(other), "$other")
        }
    }

    @Test
    fun `start is one text of ids of 20 characters, and items not in it are last`() {
        assertEquals(listOf(a, b, c), sorted(mapOf("start" to a + b + c)))
        assertEquals(listOf(b, c, a), sorted(mapOf("start" to b)))
    }

    @Test
    fun `a placed item goes by its place`() {
        assertEquals(listOf(b, a, c), sorted(mapOf("start" to a + b + c, "placed" to mapOf(b to "1"))))
    }

    @Test
    fun `an entry that is no place is read as none`() {
        for (junk in listOf<Any?>(null, true, 5L, 1.5, "", "10", "a b", listOf("1"), mapOf("1" to "1"))) {
            val data = mapOf("start" to a + b + c, "placed" to mapOf(c to junk))
            assertEquals(listOf(a, b, c), sorted(data), "$junk")
        }
    }

    @Test
    fun `a document without start and placed, or with others of another type, orders by the time of the add`() {
        val junk = listOf<Any?>(null, "", 1L, true, listOf(a), mapOf(a to "1"))
        for (start in junk) assertEquals(listOf(c, b, a), sorted(mapOf("start" to start)), "start $start")
        for (placed in listOf<Any?>(null, "1", 1L, listOf(a))) {
            assertEquals(listOf(c, b, a), sorted(mapOf("placed" to placed)), "placed $placed")
        }
        assertEquals(listOf(c, b, a), sorted(emptyMap()))
    }

    @Test
    fun `an entry that is no place still counts among those without an item, and a move takes it out`() {
        val gone = (1000..1500).associate { "$it".padEnd(ID, 'x') to true }
        val move = handOrder(mapOf("placed" to gone)).move(items, a, Drop.Above(c))

        assertEquals(gone.keys, move?.takeOut)
    }

    private companion object {
        const val ID = 20
    }
}
