package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.HistoryChange.Edit
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Move
import dk.bjarkebjarke.tally.domain.list.HistoryChange.SetHave
import dk.bjarkebjarke.tally.testing.FakeItemOrders
import dk.bjarkebjarke.tally.testing.FakeItems
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import java.time.Instant
import kotlin.random.Random

// trace: M3-25 ITEM-08.15
// trace: M3-25.3 ITEM-08.15
// trace: M3-25.4 ITEM-08.15

private val ROWS = listOf("Milk", "Eggs", "Bread", "Jam").mapIndexed { at, name -> handItem(name, at.toLong()) }
private val LIST =
    TallyList("l1", ListKind.PLAIN, "L", "me", null, ROWS[0].createdAt, ROWS[0].createdAt, ROWS.size, 0)
        .copy(sort = ItemOrder.HAND)

/** One list in My order, the user's own phone; what [seeded] writes is another phone's. */
private class MovingPhone {
    val items = FakeItems("me")
    val orders = FakeItemOrders(items)
    val steps = items.steps

    suspend fun open(placed: Map<String, String> = emptyMap()) {
        items.seed(LIST, ROWS)
        seeded(placed)
        now()
    }

    fun seeded(placed: Map<String, String>) = orders.seed("l1", OpenOrder.ByHand(HandOrder(ROWS.map { it.id }, placed)))

    suspend fun now() = items.open("l1").first() as OpenList.Open

    suspend fun order() = (orders.open("l1").first() as OpenOrder.ByHand).order

    /** The rows as shown, each with its name and tick. */
    suspend fun rows() = order().sort(now().items).map { Triple(it.id, it.name, it.have) }

    suspend fun ids() = rows().map { it.first }

    /** Moves [id], and answers the move written, if any. */
    suspend fun move(
        id: String,
        step: MoveStep,
    ): HandMove? {
        val move = menuMoves(ids(), id)[step]?.let { movePlan(order(), now(), id, it) }
        return move?.also { orders.move("l1", it) shouldBe OrderMove.Queued }
    }

    /** Someone else makes [change] of the item [id] on the server; null: removed. */
    suspend fun theirs(
        id: String,
        change: (ListItem) -> ListItem?,
    ) = now().let { (list, items) ->
        val left = items.mapNotNull { if (it.id == id) change(it)?.copy(updatedBy = "anna") else it }
        this.items.seed(list, left)
    }
}

private fun phone(
    placed: Map<String, String> = emptyMap(),
    test: suspend MovingPhone.() -> Unit,
) = runTest {
    MovingPhone().run {
        open(placed)
        test()
    }
}

/** The place of Milk that nobody moved, the first in the start (K2). */
private val OWN_PLACE = Places.ofStart(0)

private val done = { change: Move, name: String -> ItemStep.Done(change, name) }

class MoveStepsTest :
    FunSpec({
        test("a move goes back to where the item was, and on again") {
            for (placed in listOf(emptyMap(), mapOf("Milk" to "X"))) {
                phone(placed) {
                    val before = ids()
                    val from = placed["Milk"] ?: OWN_PLACE
                    val step = if (placed.isEmpty()) MoveStep.BOTTOM else MoveStep.TOP
                    val there = move("Milk", step)!!.places.getValue("Milk")
                    val after = ids()
                    steps.offered("l1").first() shouldBe StepsOffered(undo = true)

                    steps.undo("l1") shouldBe done(Move(there, from), "Milk")
                    ids() shouldBe before
                    order().place("Milk") shouldBe from
                    steps.undo("l1") shouldBe ItemStep.Nothing
                    steps.redo("l1") shouldBe done(Move(from, there), "Milk")
                    ids() shouldBe after
                    steps.redo("l1") shouldBe ItemStep.Nothing
                }
            }
        }

        test("K16: the Undo of a move of an unconfirmed add writes the place of its time once that is confirmed") {
            val at = ROWS[0].createdAt
            for ((time, places) in listOf(null to emptyMap(), at to mapOf("Milk" to Places.ofCreation(at)))) {
                val history = OpenHistory("me").apply { moved(HandMove(ROWS[0], mapOf("Milk" to "X"), setOf(), null)) }
                val (move) = history.plan(history.stacks().undo.single(), ROWS[0], time, 4, "X") as StepPlan.Move
                (move.places to move.takeOut) shouldBe (places to setOf("Milk") - places.keys)
            }
        }

        test("rename, move, tick, move: four Undos and four Redos go through them in the order made") {
            phone {
                val states = mutableListOf(rows())
                items.save("l1", ROWS[0], ItemFields("Oat milk"), have = false)
                states += rows()
                move("Milk", MoveStep.BOTTOM)
                states += rows()
                items.setHave("l1", "Milk", true)
                states += rows()
                move("Eggs", MoveStep.DOWN)
                states += rows()
                for (state in states.dropLast(1).asReversed()) {
                    steps.undo("l1").shouldBeInstanceOf<ItemStep.Done>()
                    rows() shouldBe state
                }
                for (state in states.drop(1)) {
                    steps.redo("l1").shouldBeInstanceOf<ItemStep.Done>()
                    rows() shouldBe state
                }
            }
        }

        test("a new move ends the redo of a tick, and a new tick that of a move") {
            phone {
                items.setHave("l1", "Eggs", true)
                steps.undo("l1")
                steps.offered("l1").first() shouldBe StepsOffered(redo = true)
                move("Milk", MoveStep.DOWN)
                steps.redo("l1") shouldBe ItemStep.Nothing
                steps.undo("l1")
                steps.offered("l1").first() shouldBe StepsOffered(redo = true)
                items.setHave("l1", "Eggs", true)
                steps.offered("l1").first() shouldBe StepsOffered(undo = true)
            }
        }

        test("undoing all of any moves and other changes gives back each state, and redoing them each one again") {
            var moves = 0
            checkAll(200, Arb.long()) { seed ->
                val rnd = Random(seed)
                phone {
                    val states = mutableListOf(rows())
                    repeat(8) {
                        val item = now().items.random(rnd)
                        when (rnd.nextInt(6)) {
                            0 -> items.setHave("l1", item.id, !item.have)
                            1 -> items.save("l1", item, ItemFields("${item.name}+"), item.have)
                            2 -> if (now().items.size > 2) items.delete("l1", item.id)
                            else -> move(item.id, MoveStep.entries.random(rnd))?.let { moves++ }
                        }
                        if (rows() != states.last()) states += rows()
                    }
                    for (state in states.dropLast(1).asReversed()) {
                        steps.undo("l1").shouldBeInstanceOf<ItemStep.Done>()
                        rows() shouldBe state
                    }
                    steps.undo("l1") shouldBe ItemStep.Nothing
                    for (state in states.drop(1)) {
                        steps.redo("l1").shouldBeInstanceOf<ItemStep.Done>()
                        rows() shouldBe state
                    }
                }
            }
            moves shouldBeGreaterThan 0
        }

        test("a move of an item that is gone since is dropped as any change of it, with the last name seen") {
            phone {
                move("Milk", MoveStep.BOTTOM)
                theirs("Milk") { it.copy(name = "Oat milk") }
                theirs("Milk") { null }
                steps.undo("l1") shouldBe ItemStep.ChangedSince("Oat milk")
                steps.undo("l1") shouldBe ItemStep.Nothing
            }
        }

        // M3.md H4, M2.md K16: the place decides, whoever gave it
        test("a move stays when the item has another place since, and the tap says so when nothing is older") {
            for (redo in listOf(false, true)) {
                phone {
                    val mine = move("Milk", MoveStep.BOTTOM)!!.places
                    if (redo) steps.undo("l1")
                    seeded(mine + ("Milk" to "H"))
                    val before = ids()
                    val tap = if (redo) steps::redo else steps::undo
                    tap("l1") shouldBe ItemStep.MovedSince("Milk")
                    ids() shouldBe before
                    order().place("Milk") shouldBe "H"
                    tap("l1") shouldBe ItemStep.Nothing // it is dropped
                }
            }
        }

        test("a move stays when a later move of a neighbour, mine or not, gave the item a new place") {
            for (theirs in listOf(false, true)) {
                phone {
                    val mine = move("Eggs", MoveStep.TOP)!!.places
                    seeded(mine + ("Milk" to mine.getValue("Eggs"))) // another phone moved Milk there at the same time
                    val between = order().move(now().items, "Jam", Drop.Below("Milk"))!!
                    between.places.keys shouldBe setOf("Jam", "Eggs") // no place is left between those two (K4)
                    if (theirs) {
                        orders.seed("l1", OpenOrder.ByHand(order().after(between)))
                    } else {
                        orders.move("l1", between)
                        steps.undo("l1") shouldBe done(Move(between.places["Jam"], Places.ofStart(3)), "Jam")
                    }
                    val before = ids()
                    steps.undo("l1") shouldBe ItemStep.MovedSince("Eggs")
                    ids() shouldBe before
                    before.take(2) shouldBe if (theirs) listOf("Milk", "Jam") else listOf("Milk", "Eggs")
                }
            }
        }

        test("after any moves of someone else a tap gives only my item its place back, or it writes nothing") {
            val seen = mutableSetOf<Pair<Boolean, Boolean>>()
            checkAll(200, Arb.long()) { seed ->
                val rnd = Random(seed)
                val redo = rnd.nextBoolean()
                phone {
                    val mine = move("Milk", listOf(MoveStep.DOWN, MoveStep.BOTTOM).random(rnd))!!.places["Milk"]
                    if (redo) steps.undo("l1")
                    var order = order()
                    repeat(rnd.nextInt(1, 4)) {
                        val (id, anchor) = ROWS.map(ListItem::id).shuffled(rnd)
                        order = order.move(ROWS, id, Drop.Below(anchor))?.let(order::after) ?: order
                    }
                    orders.seed("l1", OpenOrder.ByHand(order))
                    val before = ROWS.associate { row -> row.id to order.place(row.id) }
                    val (from, to) = if (redo) OWN_PLACE to mine else mine to OWN_PLACE
                    val same = before["Milk"] == from
                    val tap = if (redo) steps::redo else steps::undo
                    tap("l1") shouldBe if (same) done(Move(from, to), "Milk") else ItemStep.MovedSince("Milk")
                    val after = order()
                    ROWS.associate { row -> row.id to after.place(row.id) } shouldBe
                        if (same) before + ("Milk" to to) else before
                    seen += redo to same
                }
            }
            seen.size shouldBe 4
        }

        test("the tap passes over a move with another place and takes back what is older, and counts both kinds") {
            phone {
                items.save("l1", ROWS[1], ItemFields("6 eggs"), have = false)
                items.setHave("l1", "Bread", true)
                val mine = move("Milk", MoveStep.BOTTOM)!!.places
                seeded(mine + ("Milk" to "H"))
                theirs("Bread") { it.copy(have = false) }
                val back = ItemStep.Done(HistoryChange.Edit(ItemFields("6 eggs"), ItemFields("Eggs")), "6 eggs")
                steps.undo("l1") shouldBe ItemStep.Skipped(2, back)
            }
        }

        test("what someone else does to the item or to another one's place does not keep my move from going back") {
            phone {
                val mine = move("Milk", MoveStep.BOTTOM)!!.places
                theirs("Milk") { it.copy(name = "Oat milk", have = true) }
                seeded(mine + ("Jam" to "0V"))
                steps.undo("l1") shouldBe done(Move(mine["Milk"], OWN_PLACE), "Oat milk")
                ids() shouldBe listOf("Jam", "Milk", "Eggs", "Bread")
                rows().single { it.first == "Milk" } shouldBe Triple("Milk", "Oat milk", true)
            }
        }

        test("a move is no change of the item: what others changed before and after it still counts for the rename") {
            for (first in listOf(false, true)) {
                phone {
                    items.save("l1", ROWS[0], ItemFields("Oat milk"), have = false)
                    if (!first) move("Milk", MoveStep.BOTTOM)
                    for (name in listOf("Soy milk", "Oat milk")) theirs("Milk") { it.copy(name = name) } // and back
                    if (first) move("Milk", MoveStep.BOTTOM)
                    steps.undo("l1").shouldBeInstanceOf<ItemStep.Done>()
                    steps.undo("l1") shouldBe ItemStep.ChangedSince("Oat milk")
                    rows().first() shouldBe Triple("Milk", "Oat milk", false)
                }
            }
        }

        test("a move does not keep a refused Undo of a removal from giving its step back when the list is full") {
            val history = OpenHistory("me")
            val milk = ROWS[0]
            val values = milk.kept(milk.createdAt)
            val removed = history.note("Milk", milk, HistoryChange.Remove(values, mine = true)).also(history::settled)
            val back = history.note("Milk", null, HistoryChange.Add(values), undoes = removed).also(history::settled)
            history.moved(HandMove(milk, mapOf("Milk" to "X"), emptySet(), before = null))
            history.denied(back)
            history.seen { emptyList() }
            history.denied(back, full = true)
            val move = checkNotNull(history.stacks().next(redo = false))
            history.plan(move, null, null, 1) shouldBe StepPlan.ChangedSince
            val step = checkNotNull(history.stacks().next(redo = false))
            history.plan(step, null, null, 1).shouldBeInstanceOf<StepPlan.Write>()
        }

        test("a move says the name in the copy that the tap reads, also of an item that I ticked too") {
            for (ticked in listOf(false, true)) {
                val history = OpenHistory("me")
                val milk = ROWS[0]
                if (ticked) history.settled(history.note("Milk", milk, SetHave(true)))
                history.moved(HandMove(milk, mapOf("Milk" to "X"), emptySet(), before = null))
                history.seen { emptyList() }
                history.name("Milk") shouldBe "Milk"
                val step = checkNotNull(history.stacks().next(redo = false))
                history.plan(step, milk.copy(name = "Oat milk"), null, 4, "X").shouldBeInstanceOf<StepPlan.Move>()
                history.name("Milk") shouldBe "Oat milk"
            }
        }

        test("a move put on again among others' changes leaves the steps of my other changes as they are") {
            val at = { ms: Long -> Instant.ofEpochMilli(ms) }
            val (milk, oat, soy) = listOf("Milk", "Oat milk", "Soy milk").map { ItemFields(it) }
            val moved = HistoryEntry("a", at(10), "Milk", Move(null, "V"))
            val back = HistoryEntry("b", at(11), "Milk", Move("V", null), undoes = "a")
            val again = HistoryEntry("f", at(50), "Milk", Move(null, "V"), redoes = "a")
            val undo = { mine: List<HistoryEntry>, hers: HistoryChange ->
                val anna = mapOf("anna" to listOf(HistoryEntry("d", at(30), "Milk", hers)))
                History.stacks(listOf(moved, back) + mine + again, others = anna).undo
            }

            // My removal, made without having seen her tick, brings the item back with it.
            val removal = HistoryChange.Remove(ItemValues(milk, have = false, createdAt = null), mine = false)
            val removed = undo(listOf(HistoryEntry("e", at(40), "Milk", removal, base = at(20))), SetHave(true))
            removed
                .first { it.id == "e" }
                .change
                .shouldBeInstanceOf<HistoryChange.Remove>()
                .item.have shouldBe true

            // My late Undo of a rename replaced her name: the move, put on again after that, is taken back first.
            val rename = HistoryEntry("c", at(20), "Milk", Edit(milk, oat))
            val late = HistoryEntry("e", at(40), "Milk", Edit(oat, milk), undoes = "c", base = at(25))
            undo(listOf(rename, late), Edit(oat, soy)).last().last shouldBe again
        }

        // trace: M3-11.1.3.1.1 ITEM-06.4
        test("a move is no write of the item: my late Undo of the add takes off all that I did, whoever moved it") {
            val at = { ms: Long -> Instant.ofEpochMilli(ms) }
            val (milk, oat) = listOf("Milk", "Oat milk").map { ItemFields(it) }
            val added = ItemValues(milk, have = false, createdAt = at(1))
            val wanted = listOf(emptyList(), listOf("a"))
            for (who in listOf("me", "anna")) {
                val move = HistoryEntry("c", at(30), "Milk", Move(null, "V"))
                val mine =
                    listOf(
                        HistoryEntry("a", at(10), "Milk", HistoryChange.Add(added)),
                        HistoryEntry("b", at(20), "Milk", Edit(milk, oat), base = at(10)),
                        // My other phone had seen only the add.
                        HistoryEntry("d", at(40), "Milk", HistoryChange.Remove(added, mine = true), "a", base = at(10)),
                    ) + listOfNotNull(move.takeIf { who == "me" })
                val anna = mapOf("anna" to listOfNotNull(move.takeIf { who == "anna" }))
                val stacks = History.stacks(mine, others = anna)
                withClue(who) { listOf(stacks.undo, stacks.redo).map { it.map { step -> step.id } } shouldBe wanted }
            }
        }

        // A move, its Undo and its Redo have no base (H12).
        // trace: M3-11.1.3.1.1 ITEM-07.1 ITEM-07.4
        test("a phone that did not know that my add was undone and redone still undoes or redoes my move") {
            val at = { ms: Long -> Instant.ofEpochMilli(ms) }
            val added = ItemValues(ItemFields("Milk"), have = false, createdAt = at(1))
            val (on, off) = Move(null, "V") to Move("V", null)
            val add = HistoryEntry("a", at(10), "Milk", HistoryChange.Add(added))
            val move = HistoryEntry("b", at(20), "Milk", on)
            val undone = HistoryEntry("c", at(22), "Milk", off, undoes = "b")
            val redone = HistoryEntry("d", at(24), "Milk", on, redoes = "b")
            val addUndone =
                HistoryEntry("e", at(30), "Milk", HistoryChange.Remove(added, mine = true), undoes = "a", base = at(10))
            val addRedone = HistoryEntry("f", at(40), "Milk", HistoryChange.Add(added), redoes = "a", base = at(30))
            val renames =
                listOf("Milk", "Bread").map { item ->
                    val rename = Edit(ItemFields(item), ItemFields("$item+"))
                    HistoryEntry("g", at(45), item, rename, base = at(40))
                }
            val back = listOf(addUndone, addRedone)
            val twice = listOf(add, move, undone, redone) + back
            val lateUndo = HistoryEntry("h", at(50), "Milk", off, undoes = "b")
            val lateRedo = HistoryEntry("h", at(50), "Milk", on, redoes = "b")
            val cases =
                listOf(
                    listOf(add, move) + back + lateUndo to listOf(listOf("a"), listOf("b")),
                    twice + lateRedo to listOf(listOf("a", "b"), listOf()),
                ) + renames.map { twice + it + lateRedo to listOf(listOf("a", "b", "g"), listOf()) } // H1: newer on top
            for ((mine, wanted) in cases) {
                for (others in listOf(null, emptyMap<String, List<HistoryEntry>>())) {
                    val stacks = History.stacks(mine, others = others)
                    withClue(mine) {
                        listOf(stacks.undo, stacks.redo).map {
                            it.map { step ->
                                step.id
                            }
                        } shouldBe wanted
                    }
                }
            }
        }
    })
