package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.time.Instant
import kotlin.random.Random

// trace: M2-270.6.1 ITEM-08.2 ITEM-08.3 ITEM-08.8
// trace: M2-270.3
// trace: M2-270.6

private const val RUNS = 500

private fun list(
    itemCount: Int,
    kind: ListKind = ListKind.PLAIN,
) = TallyList("l", kind, "Food", "ann", null, Instant.EPOCH, Instant.EPOCH, itemCount, 0)

/** What choosing an order writes (M2.md K7, K8). */
class OrderPlanTest :
    FunSpec({
        test("the first choice of My order is the start, a later choice sets the sort alone, and no change nothing") {
            orderPlan(ItemOrder.KIND, started = false, ItemOrder.HAND) shouldBe OrderPlan.Start
            orderPlan(ItemOrder.KIND, started = true, ItemOrder.HAND) shouldBe OrderPlan.Sort(ItemOrder.HAND)
            orderPlan(ItemOrder.HAND, started = true, ItemOrder.KIND) shouldBe OrderPlan.Sort(ItemOrder.KIND)
            orderPlan(ItemOrder.KIND, started = false, ItemOrder.KIND) shouldBe OrderPlan.Nothing
            orderPlan(ItemOrder.KIND, started = true, ItemOrder.KIND) shouldBe OrderPlan.Nothing
            orderPlan(ItemOrder.HAND, started = true, ItemOrder.HAND) shouldBe OrderPlan.Nothing
        }

        test("the start holds the items that Missing hides, in today's order") {
            val items = "milk bread eggs apples".split(" ").map { handItem(it).copy(have = 'k' in it || 'g' in it) }
            filterItems(items, ItemFilter.MISSING).size shouldBe 2
            startIds(list(4), items, fromServer = false) shouldBe listOf("apples", "bread", "eggs", "milk")
        }

        test("the phone's copy starts the order only with as many items as the list counts") {
            val items = listOf(handItem("a"), handItem("b"))
            startIds(list(1), items, fromServer = false) shouldBe null
            startIds(list(2), items, fromServer = false) shouldBe listOf("a", "b")
            startIds(list(3), items, fromServer = false) shouldBe null
            startIds(list(1), emptyList(), fromServer = false) shouldBe null
            startIds(list(0), emptyList(), fromServer = false) shouldBe emptyList()
        }

        test("items still to be sent are in the start, but do not make up for one the phone's copy misses") {
            val (a, b) = listOf(handItem("a"), handItem("b"))
            startIds(list(0), emptyList(), fromServer = false, unsent = listOf(b, a)) shouldBe listOf("a", "b")
            startIds(list(1), listOf(b), fromServer = false, unsent = listOf(b, a)) shouldBe listOf("a", "b")
            startIds(list(2), listOf(a), fromServer = false, unsent = listOf(b)) shouldBe null
            startIds(list(9), listOf(b), fromServer = true, unsent = listOf(a)) shouldBe listOf("a", "b")
        }

        test("an item whose new name is still to be sent starts where that name puts it, as the screen shows it") {
            val (a, b) = listOf(handItem("a"), handItem("b"))
            val unsent = listOf(a.copy(name = "c"))
            startIds(list(2), listOf(a, b), fromServer = false, unsent) shouldBe listOf("b", "a")
        }

        test("the server's answer is the whole list, whatever the copy of the list counts") {
            startIds(list(9), listOf(handItem("b"), handItem("a")), fromServer = true) shouldBe listOf("a", "b")
            startIds(list(9), emptyList(), fromServer = true) shouldBe emptyList()
        }

        test("My order first looks exactly like today's order, and a later add is last") {
            checkAll(RUNS, Arb.long()) { seed ->
                val rnd = Random(seed)
                val kind = ListKind.entries.random(rnd)
                val items =
                    List(rnd.nextInt(0, 12)) {
                        handItem("i$it", rnd.nextLong(0, 3)).copy(
                            name = "abå".random(rnd).toString(),
                            have = rnd.nextBoolean(),
                            releaseYear = listOf(null, 1927, 1979).random(rnd),
                        )
                    }
                val today = sortItems(kind, items)
                val order = HandOrder(checkNotNull(startIds(list(items.size, kind), items, false)), emptyMap())
                order.sort(items) shouldBe today
                val added = handItem("a", 9)
                order.sort(items + added) shouldBe today + added
            }
        }
    })
