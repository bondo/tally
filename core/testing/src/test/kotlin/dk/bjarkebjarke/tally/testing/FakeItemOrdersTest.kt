package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.OpenOrder
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test

// trace: M2-270.5.1 ITEM-08.2

class FakeItemOrdersTest {
    private val orders = FakeItemOrders()

    private fun shown(listId: String) = runBlocking { orders.open(listId).first() }

    @Test
    fun aListIsInTodaysOrderTillItIsSeeded() {
        shown("films") shouldBe OpenOrder.Today
    }

    @Test
    fun aSeededOrderIsShownForThatListAlone() {
        orders.seed("films", OpenOrder.NoDocument)

        shown("films") shouldBe OpenOrder.NoDocument
        shown("food") shouldBe OpenOrder.Today
    }
}
