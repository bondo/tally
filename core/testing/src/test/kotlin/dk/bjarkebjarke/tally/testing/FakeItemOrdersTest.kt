package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.HandMove
import dk.bjarkebjarke.tally.domain.list.HandOrder
import dk.bjarkebjarke.tally.domain.list.HistoryChange
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ItemStep
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenOrder
import dk.bjarkebjarke.tally.domain.list.OrderChoice
import dk.bjarkebjarke.tally.domain.list.OrderMove
import dk.bjarkebjarke.tally.domain.list.TallyList
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import java.time.Instant

// trace: M2-270.5.1
// trace: M2-270.6.1
// trace: M2-270.6.2
// trace: M3-25.5 ITEM-08.15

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

    @Test // R1-03 of #1900: the step was dropped
    fun aMoveIsTakenBackAndMadeAgainWhileTheListIsInTodaysOrderButNotWithoutAnOrderDocument() =
        runBlocking<Unit> {
            val items = FakeItems("me")
            val list = TallyList("food", ListKind.PLAIN, "Food", "me", null, Instant.EPOCH, Instant.EPOCH, 1, 0)
            items.seed(list, listOf(MILK))
            items.open("food").first()
            val linked = FakeItemOrders(items)
            linked.seed("food", OpenOrder.ByHand(HandOrder(listOf("milk"), emptyMap())))
            linked.move("food", HandMove(MILK, mapOf("milk" to "V"), emptySet(), before = null))
            linked.seed("food", OpenOrder.Today)

            val own = "W000000000V" // by its time (K2)
            val back = ItemStep.Done(HistoryChange.Move("V", own), "Milk")
            items.steps.undo("food") shouldBe back
            items.steps.redo("food") shouldBe ItemStep.Done(HistoryChange.Move(own, "V"), "Milk")
            linked.open("food").first() shouldBe OpenOrder.Today

            linked.seed("food", OpenOrder.NoDocument)
            repeat(2) { items.steps.undo("food") shouldBe ItemStep.Failed } // the step stays
            linked.seed("food", OpenOrder.ByHand(HandOrder(listOf("milk"), mapOf("milk" to "V"))))
            items.steps.undo("food") shouldBe back
        }

    @Test // R1-03 of #1919
    fun aMoveOnAListThatNeverHadAnOrderIsPassedOver() =
        runBlocking<Unit> {
            val items = FakeItems("me")
            val list = TallyList("food", ListKind.PLAIN, "Food", "me", null, Instant.EPOCH, Instant.EPOCH, 1, 0)
            items.seed(list, listOf(MILK))
            items.open("food").first()
            val linked = FakeItemOrders(items)
            linked.move("food", HandMove(MILK, mapOf("milk" to "V"), emptySet(), before = null))
            linked.move("food", HandMove(MILK, emptyMap(), setOf("milk"), before = "V")) // no document is not no place
            items.steps.undo("food") shouldBe ItemStep.Skipped(2, ItemStep.Nothing)
            items.steps.undo("food") shouldBe ItemStep.Nothing
        }
}
