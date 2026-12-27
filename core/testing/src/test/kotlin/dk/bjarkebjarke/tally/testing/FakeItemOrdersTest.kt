package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.OpenOrder
import dk.bjarkebjarke.tally.domain.list.OrderChoice
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test

// trace: M2-270.5.1
// trace: M2-270.6.1

class FakeItemOrdersTest {
    private val orders = FakeItemOrders()

    private fun shown(listId: String) = runBlocking { orders.open(listId).first() }

    @Test
    fun aSeededOrderIsShownForThatListAloneAndTheOthersAreInTodaysOrder() {
        orders.seed("films", OpenOrder.NoDocument)

        shown("films") shouldBe OpenOrder.NoDocument
        shown("food") shouldBe OpenOrder.Today
    }

    @Test
    fun aChoiceIsKeptAndAnsweredAsTheTestSays() =
        runBlocking<Unit> {
            orders.choose("films", ItemOrder.HAND) shouldBe OrderChoice.Queued
            orders.answer = OrderChoice.NeedsConnection
            orders.choose("food", ItemOrder.KIND) shouldBe OrderChoice.NeedsConnection

            orders.chosen shouldBe listOf("films" to ItemOrder.HAND, "food" to ItemOrder.KIND)
        }
}
