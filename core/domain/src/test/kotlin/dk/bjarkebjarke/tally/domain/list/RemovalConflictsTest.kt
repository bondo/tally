package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.HistoryChange.Add
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Edit
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Remove
import dk.bjarkebjarke.tally.domain.list.HistoryChange.SetHave
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

// trace: M3-11.1.1 SYNC-04.1 SYNC-04.2 SYNC-04.4 SYNC-04.5 SYNC-04.6

private const val ME = "me"
private const val ANNA = "anna"
private const val MILK = "Milk"
private const val OAT = "Oat milk"
private const val SKIMMED = "Skimmed"

private fun rename(
    from: String,
    to: String,
) = Edit(ItemFields(from), ItemFields(to))

/** Milk as my phone saw it at first, for a removal of mine and its Undo. */
private val SEEN = World().values(MILK)
private val REMOVAL = Remove(SEEN, mine = false)

/** A removal of mine through a conflict; the helpers and the edits are in [ConflictsTest]. */
class RemovalConflictsTest :
    FunSpec({
        test("H5: an item that she renamed and ticked, removed unseen, comes back as she left it, also in two steps") {
            for (undone in listOf(false, true)) {
                for ((name, had) in listOf(OAT to true, OAT to false, MILK to true)) {
                    val world = World()
                    if (name == OAT) world.by(ANNA, MILK, rename(MILK, OAT))
                    if (had) world.by(ANNA, MILK, SetHave(true))
                    val mine = world.offline(REMOVAL)
                    if (undone) world.offline(Add(SEEN), undoes = mine)
                    world.stacks().undo.forEach { (it.half to it.by) shouldBe (ConflictHalf.Other to setOf(ANNA)) }
                    world.all() shouldBe List(if (undone && name == OAT && had) 2 else 1) { name }
                    world.values(MILK) shouldBe ItemValues(ItemFields(name), had, SEEN.createdAt)
                    world.all(undo = false).last() shouldBe "(removed)"
                    world.all()
                    world.values(MILK) shouldBe ItemValues(ItemFields(name), had, SEEN.createdAt)
                }
            }
        }

        // trace: M3-11.1.3 SYNC-04.1 SYNC-04.4
        test("H4: offline I remove, undo and redo, and she wrote it again: only her second value is shown") {
            for ((first, second) in listOf(
                rename(MILK, OAT) to rename(MILK, "Soy milk"),
                SetHave(true).let { it to it },
            )) {
                val world = World()
                world.by(ANNA, MILK, first)
                val mine = world.offline(REMOVAL)
                world.offline(Add(SEEN), undoes = mine)
                world.by(ANNA, MILK, second)
                world.offline(REMOVAL, redoes = mine)
                repeat(2) {
                    world.all() shouldBe listOf((second as? Edit)?.after?.name ?: MILK)
                    world.values(MILK).have shouldBe (second is SetHave)
                    world.all(undo = false)
                }
            }
        }

        test("H4: offline I remove, undo and redo, and she only ticked it before the Redo: both are shown") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            val mine = world.offline(REMOVAL)
            world.offline(Add(SEEN), undoes = mine)
            world.by(ANNA, MILK, SetHave(true))
            world.offline(REMOVAL, redoes = mine)
            repeat(2) {
                world.all().last() shouldBe OAT
                world.values(MILK).have shouldBe true
                world.all(undo = false).last() shouldBe "(removed)"
            }
        }

        test("H8: an item that I added and she renamed, removed unseen, comes back with me as its adder") {
            val world = World()
            world.by(ME, "new", Add(SEEN))
            val seen = world.clock
            world.by(ANNA, "new", rename(MILK, OAT))
            world.by(ME, "new", Remove(SEEN, mine = true), seen)
            world.tap()
            world.items.getValue("new").let { it.name to it.createdBy } shouldBe (OAT to ME)
        }

        test("H5: an early Undo of a removal lands after a later change of mine: that one is still undone first") {
            val world = World(MILK, "Bread")
            world.by(ANNA, MILK, rename(MILK, OAT))
            val mine = world.offline(REMOVAL)
            world.by(ME, "Bread", SetHave(true))
            world.offline(Add(SEEN), undoes = mine)
            world.all() shouldBe listOf(MILK, OAT)
            world.values("Bread").have shouldBe false
        }

        test("H5: a late Redo of a removal is my newest change again, with both its steps") {
            val world = World(MILK, "Bread")
            world.by(ANNA, MILK, rename(MILK, OAT))
            world.by(ANNA, MILK, SetHave(true))
            val mine = world.offline(REMOVAL)
            world.tap()
            val oat = world.values(MILK)
            world.by(ME, "Bread", SetHave(true))
            world.by(ME, MILK, Remove(oat, mine = false)) { it.copy(redoes = mine, half = ConflictHalf.Other) }
            world.offline(Add(SEEN), undoes = mine)
            repeat(2) { world.tap() }
            world.values(MILK) shouldBe oat
            world.values("Bread").have shouldBe true
        }

        test("H5: her name and both years are one step after an early Undo, and Redo walks back over it") {
            val world = World()
            world.by(ANNA, MILK, Edit(ItemFields(MILK), ItemFields(OAT, 1979, 2003)))
            world.offline(Add(SEEN), undoes = world.offline(REMOVAL))
            world.all() shouldBe listOf(OAT)
            world.all(undo = false) shouldBe listOf(MILK, "(removed)")
            world.all() shouldBe listOf(OAT)
            world.values(MILK).fields shouldBe ItemFields(OAT, 1979, 2003)
        }

        test("H4: offline I remove the item and undo that, she renames it again: her tick is shown all the same") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            world.by(ANNA, MILK, SetHave(true))
            world.offline(Add(SEEN), undoes = world.offline(REMOVAL))
            world.by(ANNA, MILK, rename(MILK, "Soy milk"))
            world.all() shouldBe listOf("${StepPlan.ChangedSince}", "Soy milk")
            world.values(MILK).have shouldBe true
        }

        test("H2: both my phones tap Redo at once after an early Undo and one that showed her name: it counts once") {
            for ((change, undo) in listOf(REMOVAL to Add(SEEN), rename(MILK, SKIMMED) to rename(SKIMMED, MILK))) {
                val world = World()
                world.by(ANNA, MILK, rename(MILK, OAT))
                val mine = world.offline(change)
                world.offline(undo, undoes = mine)
                world.tap()
                val seen = world.clock
                val back = rename(OAT, MILK)
                repeat(2) {
                    world.by(ME, MILK, back, seen) { e -> e.copy(redoes = mine, half = ConflictHalf.Other) }
                }
                world.all(undo = false) shouldBe listOf(if (change == REMOVAL) "(removed)" else SKIMMED)
            }
        }

        test("H4: her name and tick were shown in two Undos, she unticks it: Redo puts the name back once") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            world.by(ANNA, MILK, SetHave(true))
            world.offline(Add(SEEN), undoes = world.offline(REMOVAL))
            world.all() shouldBe listOf(OAT, OAT)
            world.by(ANNA, MILK, SetHave(false))
            val since = "${StepPlan.ChangedSince}"
            world.all(undo = false) shouldBe listOf(since, MILK, since) // the tick, the name, and the removal: H4
        }

        test("H5: Redo walks her name and her tick back one by one, also when my own log is all there is") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            world.by(ANNA, MILK, SetHave(true))
            world.offline(Add(SEEN), undoes = world.offline(REMOVAL))
            world.all() shouldBe listOf(OAT, OAT)
            History.stacks(world.mine).redo.map { it.change } shouldBe world.stacks().redo.map { it.change }
            repeat(2) {
                world.all(undo = false) shouldBe listOf(OAT, MILK, "(removed)")
                world.all() shouldBe listOf(OAT)
                world.values(MILK).have shouldBe true
                world.all(undo = false) shouldBe listOf("(removed)")
                world.offline(Add(SEEN), undoes = world.mine.first().id)
                world.all() shouldBe listOf(OAT, OAT)
            }
        }

        test("H4: offline I remove, undo, redo and undo, she unticks it before the Redo: no Undo ticks it again") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            world.by(ANNA, MILK, SetHave(true))
            val mine = world.offline(REMOVAL)
            world.offline(Add(SEEN), undoes = mine)
            listOf(true, false).forEach { world.by(ANNA, MILK, SetHave(it)) }
            world.offline(REMOVAL, redoes = mine)
            world.offline(Add(SEEN), undoes = mine)
            repeat(2) {
                world.all()
                world.values(MILK).have shouldBe false
                world.tap(undo = false)
            }
        }

        test("H2: one phone undid the removal unseen, the other showed her name: Redo removes the item") {
            for (first in listOf(false, true)) {
                val world = World()
                world.by(ANNA, MILK, rename(MILK, OAT))
                val mine = world.offline(REMOVAL)
                val seen = world.clock
                for (showed in listOf(first, !first)) {
                    val back = if (showed) Add(SEEN.copy(fields = ItemFields(OAT))) else Add(SEEN)
                    val half = ConflictHalf.Other.takeIf { showed }
                    world.by(ME, MILK, back, if (showed) seen else START) { it.copy(undoes = mine, half = half) }
                }
                repeat(2) {
                    world.all()
                    world.name() shouldBe OAT
                    world.all(undo = false).last() shouldBe "(removed)"
                }
            }
        }

        test("H2: the same Undo or Redo of a removal, from both my phones at once, changes no step") {
            for (undo in listOf(true, false)) {
                for (early in listOf(false, true)) {
                    val world = World()
                    world.by(ANNA, MILK, rename(MILK, OAT))
                    val mine = world.offline(REMOVAL)
                    if (early) world.offline(Add(SEEN), undoes = mine) else world.tap()
                    if (!undo) world.all(undo = false)
                    val again = world.mine.last().let { it.copy(id = "${it.id}a", at = it.at!!.plusMillis(1)) }
                    val stacks = History.stacks(world.mine + again, others = mapOf(ANNA to world.annas))
                    stacks shouldBe world.stacks()
                }
            }
        }

        test("H5: an Undo of a removal knew only an older name of hers: after a Redo her last is shown") {
            for (early in listOf(false, true)) {
                val world = World()
                world.by(ANNA, MILK, rename(MILK, OAT))
                val seen = world.clock
                world.by(ANNA, MILK, rename(OAT, "Soy milk"))
                val mine = world.offline(REMOVAL)
                if (early) world.offline(Add(SEEN), undoes = mine)
                val undo = if (early) rename(MILK, OAT) else Add(SEEN.copy(fields = ItemFields(OAT)))
                world.by(ME, MILK, undo, seen) { it.copy(undoes = mine, half = ConflictHalf.Other) }
                repeat(2) {
                    world.all(undo = false).last() shouldBe "(removed)"
                    world.all() shouldBe listOf("Soy milk")
                }
            }
        }

        test("H5: an edit and a removal of mine, both before I saw hers: the second Undo all is like the first") {
            val world = World()
            world.by(ANNA, MILK, Edit(ItemFields(MILK), ItemFields(OAT, 1979)))
            world.offline(Edit(ItemFields(MILK), ItemFields(SKIMMED, 1980)))
            world.by(ANNA, MILK, rename(SKIMMED, "Soy milk"))
            world.offline(Remove(SEEN.copy(fields = ItemFields(SKIMMED, 1980)), mine = false))
            repeat(2) {
                world.all() shouldBe List(3) { "Soy milk" } // the item, her year, and no year
                world.values(MILK).fields shouldBe ItemFields("Soy milk")
                world.all(undo = false).last() shouldBe "(removed)"
            }
        }

        test("H4: her name was shown, she renames it, offline I redo, undo and redo: undoing all shows her last") {
            for (taps in 1..3) {
                val world = World()
                world.by(ANNA, MILK, rename(MILK, OAT))
                val mine = world.offline(REMOVAL)
                world.tap()
                val (seen, oat) = world.clock to world.values(MILK)
                world.by(ANNA, MILK, rename(OAT, "Soy milk"))
                for (undo in listOf(false, true, false).take(taps)) {
                    world.by(ME, MILK, if (undo) Add(oat) else Remove(oat, mine = false), seen) {
                        it.copy(
                            undoes = mine.takeIf { undo },
                            redoes = mine.takeIf { !undo },
                            half = ConflictHalf.Other,
                        )
                    }
                }
                world.all(undo = taps != 2).last() shouldBe if (taps == 2) "(removed)" else "Soy milk"
            }
        }

        test("H2: one phone redoes and undoes the removal, the other undoes and redoes her name: Redo removes it") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            val mine = world.offline(REMOVAL)
            world.offline(Add(SEEN), undoes = mine)
            val seen = world.clock
            world.by(ME, MILK, REMOVAL, seen) { it.copy(redoes = mine) }
            for (back in listOf(Add(SEEN.copy(fields = ItemFields(OAT))), rename(MILK, OAT))) {
                world.by(ME, MILK, back, seen) { it.copy(undoes = mine, half = ConflictHalf.Other) }
            }
            world.by(ME, MILK, rename(OAT, MILK), seen) { it.copy(redoes = mine, half = ConflictHalf.Other) }
            world.all() shouldBe listOf(OAT)
            world.all(undo = false).last() shouldBe "(removed)"
        }

        // more: my other phone then undoes and redoes that name, and redoes the removal
        test("H4: a late Redo dropped her first name, an Undo that did not know shows it: no step is lost") {
            for (more in listOf(false, true)) {
                val world = World()
                world.by(ANNA, MILK, rename(MILK, OAT))
                val mine = world.offline(REMOVAL)
                world.offline(Add(SEEN), undoes = mine)
                val seen = world.clock
                world.by(ANNA, MILK, rename(MILK, "Soy milk"))
                val redo = world.by(ME, MILK, REMOVAL, seen) { it.copy(redoes = mine) }
                val name = rename(MILK, OAT).takeIf { more }
                for (back in listOfNotNull(Add(SEEN.copy(fields = ItemFields(OAT))), name)) {
                    world.by(ME, MILK, back, seen) { it.copy(undoes = mine, half = ConflictHalf.Other) }
                }
                if (more) {
                    world.stacks().next(redo = true)?.since shouldBe redo.at // not her Soy milk, from before it
                    world.by(ME, MILK, rename(OAT, MILK), seen) { it.copy(redoes = mine, half = ConflictHalf.Other) }
                    world.by(ME, MILK, REMOVAL, seen) { it.copy(redoes = mine) }
                    world.stacks().undo.map { it.half to it.by } shouldBe
                        listOf(ConflictHalf.Other to setOf(ANNA), null to emptySet())
                } else {
                    world.all(undo = false) shouldBe listOf("(removed)")
                }
                world.all().last() shouldBe "Soy milk"
                world.all(undo = false).last() shouldBe "(removed)"
            }
        }

        test("H4: a late Redo left only a value of hers that is the one I had: Undo and Redo still walk the removal") {
            val hers = listOf(ItemFields(OAT) to ItemFields(SKIMMED), ItemFields(MILK, 1979) to ItemFields(MILK, 1985))
            for ((second, third) in hers) {
                val world = World()
                world.by(ANNA, MILK, Edit(ItemFields(MILK), ItemFields(OAT, 1979)))
                world.by(ANNA, MILK, Edit(ItemFields(OAT, 1979), second))
                val mine = world.offline(REMOVAL)
                world.offline(Add(SEEN), undoes = mine)
                val seen = world.clock
                world.by(ANNA, MILK, Edit(ItemFields(MILK), third))
                world.by(ME, MILK, REMOVAL, seen) { it.copy(redoes = mine) }
                repeat(2) {
                    world.all() shouldBe listOf(third.name)
                    world.all(undo = false) shouldBe listOf("(removed)")
                }
            }
        }

        // conflict: she renamed the item before I removed it; else she brought it back herself, renamed
        test("H4: an Undo of a removal wrote only a name, over a newer one of hers: Redo leaves it alone") {
            for ((conflict, from, to) in listOf(Triple(true, MILK, OAT), Triple(false, OAT, MILK))) {
                val world = World()
                if (conflict) world.by(ANNA, MILK, rename(MILK, OAT))
                val mine = world.offline(REMOVAL)
                val back = Add(SEEN.copy(fields = ItemFields(from)))
                if (conflict) world.offline(back, undoes = mine) else world.by(ANNA, MILK, back)
                val seen = world.clock
                world.by(ANNA, MILK, rename(from, "Soy milk"))
                world.by(ME, MILK, rename(from, to), seen) { it.copy(undoes = mine, half = ConflictHalf.Other) }
                world.all(undo = false).first() shouldBe "${StepPlan.ChangedSince}"
            }
        }
    })
