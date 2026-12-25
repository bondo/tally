package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import java.time.Instant

// trace: M2-270.4 ITEM-08.1 ITEM-08.4 ITEM-08.5 ITEM-08.6 ITEM-08.7 ITEM-08.9 ITEM-08.10

internal fun handItem(
    id: String,
    created: Long = 0,
) = ListItem(id, id, false, null, null, "u", Instant.ofEpochSecond(1_800_000_000 + created), Instant.EPOCH, "u")

/** The rules' pattern and length of a place (K1, K14). */
internal val PLACE = Regex("[0-9A-Za-z]{0,49}[1-9A-Za-z]")

private val abc = listOf("a", "b", "c", "d").map { handItem(it) }

private fun HandOrder.ids(
    items: List<ListItem>,
    unconfirmed: Set<String> = emptySet(),
) = sort(items, unconfirmed).map { it.id }

private val started = HandOrder(listOf("a", "b", "c", "d"), emptyMap())

/** [order] after [move] was written. */
internal fun applied(
    placed: Map<String, String>,
    move: HandMove,
) = placed - move.takeOut + move.places

class HandOrderTest :
    FunSpec({
        test("items in start keep its order, whatever their names and times") {
            HandOrder(listOf("c", "a", "d", "b"), emptyMap()).ids(abc) shouldBe listOf("c", "a", "d", "b")
        }

        test("an item not in start is last, by createdAt and then id") {
            val items = abc + handItem("z", 1) + handItem("y", 2) + handItem("x", 2)
            started.ids(items) shouldBe listOf("a", "b", "c", "d", "z", "x", "y")
        }

        test("an unconfirmed add is last even when this phone's clock is behind") {
            val items = abc + handItem("old", 100) + handItem("new", -100)
            started.ids(items, setOf("new")) shouldBe listOf("a", "b", "c", "d", "old", "new")
        }

        test("a placed entry orders the item, ties go by createdAt and then id") {
            val items = listOf(handItem("a", 2), handItem("b", 1), handItem("c", 1))
            HandOrder(emptyList(), mapOf("a" to "5", "b" to "5", "c" to "5")).ids(items) shouldBe listOf("b", "c", "a")
        }

        test("a malformed entry and an unknown id in start or placed change nothing") {
            val bad = mapOf("d" to "", "c" to "10", "b" to "a b", "a" to "1".repeat(51), "gone" to "1")
            HandOrder(listOf("gone", "a", "b", "c", "d", "a"), bad).ids(abc) shouldBe listOf("a", "b", "c", "d")
        }

        test("a move between two rows writes one short place, and no old place to put back") {
            val move = started.move(abc, "d", Drop.Below("a"))!!
            move.places.keys shouldBe setOf("d")
            move.places.getValue("d").length shouldBeLessThanOrEqual 5
            move.takeOut.shouldBeEmpty()
            move.before shouldBe null
            HandOrder(listOf("a", "b", "c", "d"), move.places).ids(abc) shouldBe listOf("a", "d", "b", "c")
        }

        test("to the top and to the bottom step in the seventh digit") {
            started.move(abc, "c", Drop.Above("a"))!!.places shouldBe mapOf("c" to "G000Uzz")
            started.move(abc, "b", Drop.Below("d"))!!.places shouldBe mapOf("b" to "G003V01")
        }

        test("a move answers the item's old entry for Undo") {
            val order = HandOrder(listOf("a", "b", "c", "d"), mapOf("c" to "1"))
            order.move(abc, "c", Drop.Below("d"))!!.before shouldBe "1"
        }

        test("a move to where the item is, to itself, or of or beside an unknown item writes nothing") {
            started.move(abc, "b", Drop.Below("a")) shouldBe null
            started.move(abc, "b", Drop.Above("c")) shouldBe null
            started.move(abc, "b", Drop.Above("b")) shouldBe null
            started.move(abc, "gone", Drop.Above("a")) shouldBe null
            started.move(abc, "a", Drop.Above("gone")) shouldBe null
        }

        test("tied neighbours get new places with the moved item") {
            val placed = mapOf("a" to "5", "b" to "5", "c" to "7")
            val items = listOf(handItem("a", 1), handItem("b", 2), handItem("c", 3))
            val order = HandOrder(emptyList(), placed)
            val move = order.move(items, "c", Drop.Below("a"))!!
            move.places.size shouldBe 2
            HandOrder(emptyList(), applied(placed, move)).ids(items) shouldBe listOf("a", "c", "b")
            HandOrder(emptyList(), applied(placed, move) + ("c" to "7")).ids(items) shouldBe listOf("a", "b", "c")
        }

        test("a move below unconfirmed adds gives them places too, so they stay above once confirmed") {
            val items = abc + handItem("n", 10) + handItem("m", 11)
            val move = started.move(items, "a", Drop.Below("m"), setOf("n", "m"))!!
            move.places.keys shouldBe setOf("a", "n", "m")
            val later = abc + handItem("n", 900) + handItem("m", 901)
            HandOrder(listOf("a", "b", "c", "d"), move.places).ids(later) shouldBe listOf("b", "c", "d", "n", "m", "a")
        }

        test("a move above an unconfirmed add writes the moved item only") {
            val items = abc + handItem("n", 10)
            val move = started.move(items, "a", Drop.Above("n"), setOf("n"))!!
            move.places.keys shouldBe setOf("a")
        }

        test("Undo of a moved unconfirmed add puts it back") {
            val items = abc + handItem("n", 10) + handItem("m", 11)
            val new = setOf("n", "m")
            val move = started.move(items, "n", Drop.Below("m"), new)!!
            // K2: W, the microseconds of createdAt in nine digits, V.
            move.before shouldBe "W8F80aq0USV"
            val back = applied(emptyMap(), move) + ("n" to move.before!!)
            HandOrder(listOf("a", "b", "c", "d"), back).ids(items, new) shouldBe listOf("a", "b", "c", "d", "n", "m")
        }

        test("an unconfirmed add moved up writes itself and the unconfirmed adds it passes, no other row") {
            val items = abc + handItem("n", 10) + handItem("m", 11)
            val new = setOf("n", "m")
            val move = started.move(items, "m", Drop.Above("a"), new)!!
            move.places.keys shouldBe setOf("m", "n")
            val after = HandOrder(listOf("a", "b", "c", "d"), move.places)
            after.ids(items, new) shouldBe listOf("m", "a", "b", "c", "d", "n")
            val back = move.places + ("m" to move.before!!)
            HandOrder(listOf("a", "b", "c", "d"), back).ids(items, new) shouldBe listOf("a", "b", "c", "d", "n", "m")
        }

        test("Undo of a move that wrote no other unconfirmed add takes the entry out, so no clock guess is stored") {
            val items = abc + handItem("n", 10)
            val move = started.move(items, "n", Drop.Above("a"), setOf("n"))!!
            move.places.keys shouldBe setOf("n")
            move.before shouldBe null
        }

        test("an item removed and brought back keeps its place, also after another move") {
            val placed = started.move(abc, "d", Drop.Below("a"))!!.places
            val order = HandOrder(listOf("a", "b", "c", "d"), placed)
            val without = abc.filter { it.id != "d" }
            val later = applied(placed, order.move(without, "c", Drop.Above("a"))!!)
            HandOrder(listOf("a", "b", "c", "d"), later).ids(abc) shouldBe listOf("c", "a", "d", "b")
        }

        test("more than 500 entries without an item are taken out, 500 are kept") {
            fun orphans(n: Int) = (1..n).associate { "gone$it" to "1" }
            HandOrder(emptyList(), orphans(500)).move(abc, "d", Drop.Above("a"))!!.takeOut.shouldBeEmpty()
            HandOrder(emptyList(), orphans(501)).move(abc, "d", Drop.Above("a"))!!.takeOut shouldBe orphans(501).keys
        }

        test("places only a modified app could write: the list is renumbered and the move still lands") {
            val min = "0".repeat(49) + "1"
            val items = listOf(handItem("a", 1), handItem("b", 2))
            val placed = mapOf("a" to min, "b" to min)
            val move = HandOrder(emptyList(), placed).move(items, "b", Drop.Above("a"))!!
            move.places.values.forEach { PLACE.matches(it) shouldBe true }
            HandOrder(emptyList(), applied(placed, move)).ids(items) shouldBe listOf("b", "a")
        }

        test("the menu offers the moves that change the shown rows") {
            val shown = listOf("a", "b", "c", "d")
            menuMoves(shown, "a") shouldBe mapOf(MoveStep.DOWN to Drop.Below("b"), MoveStep.BOTTOM to Drop.Below("d"))
            menuMoves(shown, "b") shouldBe
                mapOf(
                    MoveStep.TOP to Drop.Above("a"),
                    MoveStep.UP to Drop.Above("a"),
                    MoveStep.DOWN to Drop.Below("c"),
                    MoveStep.BOTTOM to Drop.Below("d"),
                )
            menuMoves(shown, "d") shouldBe mapOf(MoveStep.TOP to Drop.Above("a"), MoveStep.UP to Drop.Below("b"))
            menuMoves(listOf("a"), "a") shouldBe emptyMap()
            menuMoves(shown, "gone") shouldBe emptyMap()
        }

        test("with a filter the item lands next to the rows shown, and the hidden ones stay") {
            val shown = listOf("a", "c", "d")
            val up = started.move(abc, "d", menuMoves(shown, "d").getValue(MoveStep.UP))!!
            HandOrder(listOf("a", "b", "c", "d"), up.places).ids(abc) shouldBe listOf("a", "d", "b", "c")
        }
    })
