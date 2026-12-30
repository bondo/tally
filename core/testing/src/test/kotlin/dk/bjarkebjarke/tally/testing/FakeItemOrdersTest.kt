package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.HandMove
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.OpenOrder
import dk.bjarkebjarke.tally.domain.list.OrderChoice
import dk.bjarkebjarke.tally.domain.list.OrderMove
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import java.time.Instant

// trace: M2-270.5.1
// trace: M2-270.6.1
// trace: M2-270.6.2

private val MILK = ListItem("milk", "Milk", false, null, null, null, Instant.EPOCH, Instant.EPOCH, null)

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
            orders.answer = OrderChoice.NeedsConnection
            orders.choose("films", ItemOrder.HAND) shouldBe OrderChoice.NeedsConnection
            orders.chosen shouldBe listOf("films" to ItemOrder.HAND)
        }

    @Test
    fun aMoveIsKeptAndAnsweredAsTheTestSays() =
        runBlocking<Unit> {
            val move = HandMove(MILK, mapOf("milk" to "V"), emptySet(), before = null)
            orders.move("food", move) shouldBe OrderMove.Queued
            orders.moveAnswer = OrderMove.ReadOnly
            orders.move("food", move) shouldBe OrderMove.ReadOnly
            orders.moved shouldBe listOf("food" to move, "food" to move)
        }
}
