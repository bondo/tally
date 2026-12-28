package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.HistoryChange.Add
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Edit
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Remove
import dk.bjarkebjarke.tally.domain.list.HistoryChange.SetHave
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlin.random.Random

// trace: M3-11.1.3.1.1 SYNC-04.1 SYNC-04.2 SYNC-04.4 SYNC-04.5 SYNC-04.6

private const val ANNA = "anna"
private const val MILK = "Milk"

/** Each a name, and under it a [TapCase]: its history => what Undo all shows | where Redo all ends. */
private const val CASES = """
H5: my late Undo of the add takes off her tick, which my other phone had shown: it comes back with that
  1 ->Milk; Anna Milk>Milk+; 2 Milk>-; 2 ->Milk U4; 5 Milk>Milk+ U4 Other; 2 Milk>- U2 => Milk+ | -
H5: my other phone had removed it and undone that, with her name and not her year: both come back each time
  1 ->Milk; Anna Milk>Oat; Anna Oat>Oat/1979; 3 Oat>-; 3 ->Oat U5; 2 Milk>- U2 => Oat, Oat/1979 | -
H5: she put the item back herself, and I redid and undid my removal before my Undo of the add: it stays hers
  1 ->Milk; Anna Milk>Oat; 2 Milk>-; Anna ->Milk; 2 ->Milk U4; 2 Milk>- R4; 2 ->Milk U4; 2 Milk>- U2 => Milk | -
H5: a tick that she took back was shown before my late Undo of the add: it comes back without, with her name
  1 ->Milk; Anna Milk>Milk+; Anna Milk+>Milk; Anna Milk>Oat; 2 Milk>-; 3 ->Milk+ U6 Other; 2 Milk+>- R6 Other; 4 ->Milk U6 Other; 3 Milk>- U2 => Oat | Milk
H5: my other phone renamed it after her: my late Undo of the add takes off both, and both are shown
  1 ->Milk; Anna Milk>Soy; 3 Soy>Rye; 2 Milk>- U2 => Rye, Soy | Milk
H5: the same, my other phone had put the old name back
  1 ->Milk; Anna Milk>Oat; 3 Oat>Milk; 2 Milk>- U2 => Milk, Oat | Milk
H5: she had put the old name back, and I undid a removal and the add: the item is hers too, so it comes back
  1 ->Milk; Anna Milk>Soy; Anna Soy>Milk; 2 Milk>-; 2 ->Milk U5; 2 Milk>- U2 => Milk | -
H5: I undo my removal, my rename and the add, she had renamed it: one Undo shows her name
  1 ->Milk; 2 Milk>Tea; Anna Tea>Soy; 2 Tea>-; 2 ->Tea U5; 2 Tea>Milk U3; 2 Milk>- U2 => Soy | Tea
H5: I ticked it after I had undone my removal, and so had she: my tick is mine to take back, hers is shown
  1 ->Milk; Anna Milk>Milk+; 2 Milk>-; 2 ->Milk U4; 2 Milk>Milk+; 2 Milk>- U2 => Milk+, Milk, Milk+ | Milk
H5: my other phone renamed what I added, I undid a removal and the add: nobody else wrote it, so it stays off
  1 ->Milk; 2 Milk>Rye; 2 Milk>-; 2 ->Milk U4; 2 Milk>- U2 => - | -
H5: the same with a tick: after a Redo of the add that is not there again
  1 ->Milk; 2 Milk>Milk+; 2 Milk>-; 2 ->Milk U4; 2 Milk>- U2 => - | -
H5: my other phone undoes my removal once more after my Undo of the add: the item is there, and one Undo takes it off
  1 ->Milk; 2 Milk>-; 2 ->Milk U3; 2 Milk>- U2; 3 ->Milk U3 => - | -
H5: offline I undo the add under a tick of my other phone and redo both: undoing all takes the tick off too
  1 ->Milk; 2 Milk>Milk+; 2 Milk>- U2; 2 ->Milk R2; 2 Milk>Milk+ R3 => Milk, - | Milk+
H5: the same with two names, the last one in conflict with the first
  1 ->Milk; 2 Milk>Rye; 2 Milk>Tea; 2 Milk>- U2; 2 ->Milk R2; 2 Milk>Tea R4 => Milk, - | Tea
H5: her tick was on the item that my other phone removed, her year was not: a Redo and Undo of all shows both again
  1 ->Milk; Anna Milk>Milk+; Anna Milk>Milk/1985; 3 Milk+>-; 3 ->Milk+ U5; 2 Milk>- U2 => Milk+, Milk/1985+ | -
H5: both my phones remove what I added, and one undoes its removal twice: undoing all takes the add back
  1 ->Milk; 2 Milk>Milk+; 3 Milk+>-; 4 ->Milk+ U4; 2 Milk>-; 4 ->Milk+ U4 => Milk, -, Milk, - | -
H5: both my phones remove the item, and one redoes that over the tick of the other: her tick is there at the end
  Anna Milk>Milk+; 2 Milk+>-; 2 ->Milk+ U3; 1 Milk>-; 1 ->Milk U5; 1 Milk>Milk+; 2 Milk+>- R3 => Milk+, Milk, Milk+ | -
H5: she took her tick back before my removal, and an Undo of that knew only the tick: the next one takes it off
  Anna Milk>Milk+; Anna Milk+>Milk; 1 Milk>-; 2 ->Milk+ U4 Other => Milk | -
H5: I redo a removal over a rename of mine, nobody but her wrote the name that is shown: mine does not come back
  Anna Milk>Oat; 1 Milk>-; 1 ->Milk U3; 1 Milk>Rye; 1 Milk>- R3; 1 ->Milk U3 => Oat, Oat | -
"""

/** A phone that saw only that I added Milk: it renames or removes it or not, and taps Undo, of the add too. */
private fun oneChange(rnd: Random): World {
    val phone = World().play("1 ->Milk")
    val new = ItemFields("ABC".random(rnd).toString(), listOf(null, 1980).random(rnd))
    val changes = listOf(Edit(ItemFields(MILK), new), Remove(phone.values(MILK), mine = true), null)
    changes.random(rnd)?.let { phone.by("me", MILK, it) }
    repeat(rnd.nextInt(5)) { phone.tap() }
    return phone
}

/** My add undone by a phone that did not know what was written since, and an item that both my phones removed. */
class UndoneAddConflictsTest :
    FunSpec({
        for ((name, case) in CASES.trim().lines().chunked(2)) {
            val (history, shown, mine) = case.trim().split(" => ", " | ")
            test(name) { TapCase(name, history, shown, mine).check() }
        }

        test("H4: nobody has looked for what she wrote: no Undo offers to take off what I added") {
            val world = World().play("1 ->Milk; Anna Milk>Oat; 2 Milk>-; 2 ->Milk U4; 2 Milk>- U2; 2 ->Milk U4")
            History.stacks(world.mine).undo.filter { it.id == "2" } shouldBe emptyList()
        }

        test("H5: my late Undo of an add of one item leaves the steps of another") {
            val world = World(MILK, "Bread")
            world.by("me", "Bread", Edit(ItemFields("Bread"), ItemFields("Rye")))
            world.play("1 ->Milk; 3 Milk>Oat; 3 Milk>- U3")
            world.all() shouldBe listOf("(removed)")
            world.values("Bread").fields.name shouldBe "Bread"
        }

        // She writes after my add, then the entries of two phones that saw only that add land in turn.
        test("random: Undo all ends without the item, or as she left it if she wrote it, and the same each time") {
            checkAll(1000, Arb.long()) { seed ->
                val (rnd, world) = Random(seed) to World().play("1 ->Milk")
                repeat(rnd.nextInt(4)) {
                    val now = world.values(MILK)
                    val new = ItemFields(listOf("Oat", "Soy", MILK).random(rnd), listOf(null, 1985).random(rnd))
                    world.by(ANNA, MILK, if (new == now.fields) SetHave(!now.have) else Edit(now.fields, new))
                }
                val hers = world.items[MILK]?.values?.takeIf { world.annas.isNotEmpty() }
                world.land(List(2) { oneChange(rnd) }, rnd, seen = 2)
                withClue("${world.mine} ${world.annas}") {
                    val ends = List(6) { world.all(undo = it % 2 == 0).let { world.state() } }
                    ends.drop(2) shouldBe ends.dropLast(2)
                    // A step of a rename ends on the value from before both (H5).
                    val (item, milk) = ends.first()[MILK] to ItemFields(MILK)
                    item?.have shouldBe hers?.have
                    ItemField.entries.filter {
                        item?.fields?.get(
                            it,
                        ) !in listOf(hers?.fields?.get(it), milk[it])
                    } shouldBe
                        emptyList()
                }
            }
        }
    })
