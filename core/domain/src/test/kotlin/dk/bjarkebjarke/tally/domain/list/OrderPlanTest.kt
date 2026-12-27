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

private fun named(
    name: String,
    have: Boolean = false,
    second: Long = 0,
) = handItem(name, second).copy(name = name, have = have)

/** What choosing an order writes (M2.md K7, K8). */
class OrderPlanTest :
    FunSpec({
        test("the first choice of My order is the start, and any later choice sets the sort alone") {
            orderPlan(ItemOrder.KIND, started = false, ItemOrder.HAND) shouldBe OrderPlan.Start
            orderPlan(ItemOrder.KIND, started = true, ItemOrder.HAND) shouldBe OrderPlan.Sort(ItemOrder.HAND)
            orderPlan(ItemOrder.HAND, started = true, ItemOrder.KIND) shouldBe OrderPlan.Sort(ItemOrder.KIND)
        }

        test("the order the list is in already writes nothing") {
            orderPlan(ItemOrder.KIND, started = false, ItemOrder.KIND) shouldBe OrderPlan.Nothing
            orderPlan(ItemOrder.KIND, started = true, ItemOrder.KIND) shouldBe OrderPlan.Nothing
            orderPlan(ItemOrder.HAND, started = true, ItemOrder.HAND) shouldBe OrderPlan.Nothing
        }

        test("the start holds the items that Missing hides, in today's order") {
            val items = listOf(named("milk", have = true), named("bread"), named("eggs", have = true), named("apples"))
            filterItems(items, ItemFilter.MISSING).size shouldBe 2

            startIds(list(4), items, fromServer = false) shouldBe listOf("apples", "bread", "eggs", "milk")
        }

        test("a collection starts by release year") {
            val items = listOf(named("alien").copy(releaseYear = 1979), named("metropolis").copy(releaseYear = 1927))

            startIds(list(2, ListKind.COLLECTION), items, fromServer = false) shouldBe listOf("metropolis", "alien")
        }

        test("the phone's copy starts the order only with as many items as the list counts") {
            val items = listOf(named("a"), named("b"))

            startIds(list(1), items, fromServer = false) shouldBe null
            startIds(list(2), items, fromServer = false) shouldBe listOf("a", "b")
            startIds(list(3), items, fromServer = false) shouldBe null
            startIds(list(1), emptyList(), fromServer = false) shouldBe null
        }

        test("an empty list starts with no ids") {
            startIds(list(0), emptyList(), fromServer = false) shouldBe emptyList()
        }

        test("the server's answer is the whole list, whatever the copy of the list counts") {
            startIds(list(9), listOf(named("b"), named("a")), fromServer = true) shouldBe listOf("a", "b")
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
                val added = named("a", second = 9)
                order.sort(items + added) shouldBe today + added
            }
        }
    })
