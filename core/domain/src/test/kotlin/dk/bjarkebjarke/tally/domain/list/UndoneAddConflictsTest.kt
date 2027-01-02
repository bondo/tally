package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.HistoryChange.Add
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Edit
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Remove
import dk.bjarkebjarke.tally.domain.list.HistoryChange.SetHave
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContain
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
H5: she took her year back, both my phones renamed it after that, one undid that and the add: the item stays hers
  1 ->Milk; Anna Milk>Milk/1985; Anna Milk/1985>Milk; 2 Milk>B; 2 Milk>B/1980; 2 B>Milk U5; 2 Milk>- U2 => Milk/1980, Milk | B
H5: she and I gave it the same name, and I undid mine and the add: the item stays each time
  1 ->Milk; Anna Milk>Oat; 2 Milk>Oat; 2 Oat>Milk U4; 2 Milk>- U2 => Milk | Oat
H5: she took my tick back and ticked it again, and I undid mine and the add: the item stays each time
  1 ->Milk; 2 Milk>Milk+; Anna Milk+>Milk; Anna Milk>Milk+; 3 Milk+>Milk U3; 3 Milk>- U2 => Milk | Milk+
H5: my other phone took her tick back, I undid my rename and the add: her tick is shown each time
  1 ->Milk; Anna Milk>Milk+; 3 Milk+>Milk; 2 Milk>Rye; 2 Rye>Milk U5; 2 Milk>- U2 => Milk, Milk+ | Rye
H5: I undo and redo the add under a rename of my other phone, which then undoes that: Redo puts it on again
  1 ->Milk; 2 Milk>Rye; 2 Milk>- U2; 2 ->Milk R2; 2 Rye>Milk U3 => - | Rye
H5: the same with two renames: the first one stands again, and Undo takes it back
  1 ->Milk; 2 Milk>Tea; 2 Tea>Mine; 2 Milk>- U2; 2 ->Milk R2; 2 Mine>Tea U4 => Milk, - | Mine
H5: the same with a rename and a removal that my other phone redoes
  1 ->Milk; 2 Milk>Rye; 2 Rye>-; 2 ->Rye U4; 2 Milk>- U2; 2 ->Milk R2; 2 Rye>- R4 => Rye, Milk, - | -
H5: the same with three renames: both older ones stand again
  1 ->Milk; 2 Milk>Tea; 2 Tea>Mine; 2 Mine>Rye; 2 Milk>- U2; 2 ->Milk R2; 2 Rye>Mine U5 => Tea, Milk, - | Rye
H5: my phone knew of the Undo of the add and wrote the same name as before that: only the new change is there
  1 ->Milk; 2 Milk>Rye/1970; 2 Milk>- U2; 2 ->Milk R2; 5 Milk>Rye; 5 Milk>- => Rye, Milk, - | -
H5: a change that I made after the Redo of the add, and undo, has nothing from before that below it
  1 ->Milk; 2 Milk>Tea; 2 Milk>- U2; 2 ->Milk R2; 2 Milk>Tea; 2 Tea>Milk U6; 2 Milk>Tea R6 => Milk, - | Tea
H5: the same with a rename that my other phone redoes: the older one, which it starts from, stands again
  1 ->Milk; 2 Milk>Tea; 2 Tea>Mine; 2 Mine>Tea U4; 2 Milk>- U2; 2 ->Milk R2; 2 Tea>Mine R4 => Tea, Milk, - | Mine
H5: the same with a tick that it took back, and redoes that
  1 ->Milk; 2 Milk>Milk+; 2 Milk+>Milk; 2 Milk>Milk+ U4; 2 Milk>- U2; 2 ->Milk R2; 2 Milk+>Milk R4 => Milk+, Milk, - | Milk
H5: my other phone, still offline, renames it once more and undoes that: its first rename stands again
  1 ->Milk; 2 Milk>Rye; 2 Milk>- U2; 2 ->Milk R2; 2 Rye>Milk/1970; 2 Milk/1970>Rye U6 => Milk, - | Milk/1970
H5: the same without the Undo: a new change brings nothing back
  1 ->Milk; 2 Milk>Rye; 2 Milk>- U2; 2 ->Milk R2; 2 Rye>Mine => Milk, - | Mine
H5: my Redo of the add put on again what my other phone had removed, which then redoes the removal
  1 ->Milk; 2 Milk>-; 2 ->Milk R2; 2 Milk>- U2; 2 ->Milk R2; 2 Milk>- R3 => Milk, - | -
H5: only I wrote it, my other phone's tick was shown and then I undid the add: nothing of that is there again
  1 ->Milk; 2 Milk>Milk+; 2 Milk>-; 2 ->Milk U4; 5 Milk>Milk+ U4 Other; 2 Milk>- U2 => - | -
H5: the same, the tick was not shown and I redid the add
  1 ->Milk; 2 Milk>Milk+; 2 Milk>-; 2 ->Milk U4; 2 Milk>- U2; 6 ->Milk R2 => - | -
H1: I undid and redid the add and gave it a name, unseen by my other phone, which undoes one of its two renames
  1 ->Milk; 2 Milk>Rye; 2 Milk>- U2; 2 ->Milk R2; 2 Rye>Tea; 2 Milk>Mine; 2 Mine>Milk U7; 2 Tea>Rye U6 => Milk, Milk, - | Mine
H5: my other phone undoes a rename that it made on one in conflict with mine: that one stands again
  1 ->Milk; 2 Milk>Rye; 2 Milk>Tea; 4 Tea>Oat; 3 Rye>Milk U3; 2 Milk>- U2; 7 ->Milk R2; 5 Oat>Tea U5 => Milk, - | Oat
H5: the same with one more rename in between: both older ones stand again
  1 ->Milk; 2 Milk>Rye; 2 Milk>Oat; 2 Oat>Tea; 2 Tea>Cola; 2 Rye>Milk U3; 2 Milk>- U2; 2 ->Milk R2; 2 Cola>Tea U6 => Oat, Milk, - | Cola
H5: my other phone undoes the rename in conflict itself: Redo puts it on again
  1 ->Milk; 2 Milk>Rye; 2 Milk>Tea; 2 Milk>- U2; 2 ->Milk R2; 2 Tea>Milk U4 => - | Tea
H5: a tick of which nothing is on the list does not stand again: the first Undo takes the add back
  1 ->Milk; 2 Milk>Milk+; 2 Milk>Rye; 2 Milk>- U2; 2 ->Milk R2; 2 Rye>Tea; 2 Tea>Rye U7; 2 Rye>Milk U4 => - | Tea
H1: I tick it after the Redo of the add and undo that: an untick from before that does not stand again
  1 ->Milk; 2 Milk>Milk+; 2 Milk+>Milk; 2 Milk>- U2; 2 ->Milk R2; 2 Milk>Milk+; 2 Milk+>Milk U7 => - | Milk+
H5: a rename back to the name that I added does not stand again: my add wrote that name too
  1 ->Milk; 2 Milk>Rye; 2 Rye>Milk; 2 Milk>Oat; 2 Oat>Tea; 2 Milk>- U2; 2 ->Milk R2; 2 Tea>Oat U6 => Milk, - | Tea
H5: a rename in conflict that was undone before my Undo of the add, and is redone and undone after it
  1 ->Milk; 2 Milk>Oat; 3 Oat>Milk U3; 2 Oat>Rye; 2 Rye>Oat U5; 3 Milk>- U2; 3 ->Milk R2; 2 Oat>Rye R5; 2 Rye>Oat U5 => Milk, - | Rye
H5: a tick and a year that I set after the Redo of the add are not taken for older ones
  1 ->Milk; 2 Milk>Milk+; 2 Milk>Tea; 2 Milk>- U2; 2 ->Milk R2; 2 Milk>Milk+; 2 Milk>Rye/1980; 2 Tea>Milk U4 => Milk+, Milk, - | Tea/1980+
H5: a removal in conflict is not an edit that stands again: Redo all still removes the item
  1 ->Milk; 2 Milk>Rye; 2 Milk>-; 4 ->Rye U4 Other; 2 Milk>- U2; 2 ->Milk U4; 4 Rye>Milk U3 => - | -
H5: an older rename in conflict stands again with the year of a late Undo: undoing all ends without the item
  1 ->Milk; 2 Milk>Mine/1970; 2 Milk>Rye; 2 Rye>Tea/1980; 2 Tea/1980>Tea; 2 Mine/1970>Milk U3; 2 Milk>- U2; 2 ->Milk R2; 2 Tea>Tea/1980 U6 => Milk, Milk, - | Mine/1970
H5: my other phone undoes only the first half of its rename in conflict: the half below that is still there
  1 ->Milk; 2 Milk>Rye; 2 Milk>Oat; 2 Rye>Milk U3; 2 Milk>- U2; 2 ->Milk R2; 4 Oat>Rye U4 Other => Milk, - | Oat
H5: the same after an Undo of a newer rename: the one in conflict stands again with both halves
  1 ->Milk; 2 Milk>Rye; 2 Milk>Tea; 4 Tea>Oat; 3 Rye>Milk U3; 3 Milk>- U2; 3 ->Milk R2; 4 Oat>Tea U5; 4 Tea>Rye U4 Other => Milk, - | Oat
H5: my other phone undoes and redoes its rename of a name that I had undone: that name does not come back
  1 ->Milk; 2 Milk>Rye; 3 Rye>Milk U3; 2 Rye>Oat; 3 Milk>- U2; 3 ->Milk R2; 2 Oat>Rye U5; 8 Rye>Oat R5 => Milk, - | Oat
H5: the same with a name and year, and a removal that it undoes: the rename stands again, the year does not
  1 ->Milk; 2 Milk>Tea/1980; 3 Tea/1980>Milk U3; 2 Tea/1980>Oat; 4 Milk>- U2; 4 ->Milk R2; 2 Oat>-; 2 ->Oat U8 => Milk, - | -
H5: the same with a name that the server had refused: it was never on the list, so Undo does not show it
  1 ->Milk; 2 Milk>-; 2 ->Milk U3; 2 Oat>Milk/1980; 2 Milk>- U2; 2 ->Milk R2; 2 Oat>Milk/1980 R5 => Milk, - | Milk/1980
H5: a rename in conflict of which nothing is left once a newer one is undone: only I wrote, so no Undo says otherwise
  1 ->Milk; 2 Milk>Rye; 2 Milk>Tea; 2 Rye>Milk U3; 2 Milk>- U2; 2 ->Milk R2; 2 Tea>Oat; 2 Oat>Tea U8 => Milk, - | Oat
H5: my other phone undoes its rename in conflict as a whole: the name that I redid since is not shown for it
  1 ->Milk; 2 Milk>Rye; 2 Milk>Oat; 2 Rye>Milk U3; 2 Milk>- U2; 2 ->Milk R2; 7 Milk>Rye R3; 2 Oat>Milk U4 => Milk, - | Oat
H5: a late Undo of a rename that was made on one in conflict: that one stands again with its name and year
  1 ->Milk; 2 Milk>Rye/1980; 2 Milk>Tea/1980; 2 Tea/1980>Rye/1980; 2 Milk>- U2; 6 ->Milk R2; 2 Rye/1980>Tea/1980 U5 => Milk, - | Rye/1980
H5: my other phone had undone its rename in conflict before my Undo of the add: that one does not stand again
  1 ->Milk; 2 Milk>Oat; 2 Milk>Oat; 2 Oat>Tea; 2 Oat>Milk U4; 6 Milk>- U2; 6 ->Milk R2; 2 Tea>Oat U5; 9 Oat>Oat+ => Oat, Milk, - | Oat+
H5: I undid and redid the add twice: an older rename in conflict stands again as it was before the first time
  1 ->Milk; 2 Milk>Oat; 2 Milk>Rye; 4 Rye>Tea; 2 Milk>- U2; 2 ->Milk R2; 2 Milk>- U2; 8 ->Milk R2; 4 Tea>Rye U5; 4 Rye>Tea R5 => Rye, Milk, - | Tea
H5: my other phone undoes a rename of a name that I had undone: the item can still be undone off the list
  1 ->Milk; 2 Milk>Rye; 3 Rye>Milk U3; 2 Rye>Mine/1980; 3 Milk>- U2; 3 ->Milk R2; 2 Mine/1980>Rye U5 => Milk, - | Mine/1980
H5: the same with a name that the server had refused, and two Undos and Redos of the add
  1 ->Milk; 2 Milk>- U2; 2 ->Milk R2; 2 Tea>Oat; 2 Milk>- U2; 2 ->Milk R2; 2 Oat>Tea U5 => Milk, - | Oat
H4: she renames it before and after my removal and its Undo, then I undo the add: her last name is there
  1 ->Milk; Anna Milk>Oat; 2 Milk>-; 2 ->Milk U4; Anna Milk>Soy; 2 Milk>- U2 => Soy | Milk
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

        // trace: M3-11.1.3.1.1 SYNC-04.1 SYNC-04.4
        test("H4: her log is gone, my Undo that showed her name says that she wrote it: my add stays undone") {
            val history = "1 ->Milk; Anna Milk>Soy; 2 Milk>-; 2 ->Milk U4; 2 Milk>- U2; 6 ->Soy U4 Other"
            val world = World().play(history)
            world.stacks().undo shouldBe emptyList()
            world.annas.clear()
            world.stacks().undo shouldBe emptyList()
        }

        test("H4: the same when she had put the old name back: undoing and redoing all leaves the item there") {
            val world = World().play("1 ->Milk; 2 Milk>Mine; Anna Mine>Milk; 2 Milk>- U2; 5 ->Milk U5 Other")
            world.annas.clear()
            world.hers.clear()
            repeat(3) {
                world.all()
                world.name() shouldBe MILK
                world.all(undo = false)
            }
        }

        test("H5: nobody has looked, my Undo of the add showed what she wrote: my rename can still be taken back") {
            val world = World().play("1 ->Milk; Anna Milk>Milk+; 2 Milk>Rye; 2 Milk>- U2; 5 ->Rye+ U5 Other")
            History.stacks(world.mine).undo.map { it.id } shouldBe listOf("4")
        }

        test("H4: someone put the item back without an entry, and I removed that: undoing all leaves it there") {
            val world = World().play("1 ->Milk; 2 Milk>- U2")
            world.annas -= world.by(ANNA, MILK, Add(world.removed.getValue(MILK)))
            world.play("4 Milk>-")
            world.all() shouldBe listOf(MILK)
        }

        test("H1: my other phone undoes a removal once more after I renamed another item: that is undone first") {
            val world = World(MILK, "Bread").play("1 ->Milk; 2 Milk>-; 2 ->Milk U3; 2 Milk>- U2")
            world.by("me", "Bread", Edit(ItemFields("Bread"), ItemFields("Rye")))
            world.play("4 ->Milk U3")
            world.tap()
            world.values("Bread").fields.name shouldBe "Bread"
            world.all() shouldBe listOf("(removed)")
        }

        test("H1: the same with a tick from before the add that I redid after it: that is undone first too") {
            val world = World(MILK, "Bread")
            world.by("me", "Bread", SetHave(true))
            world.play("2 ->Milk")
            world.by("me", "Bread", SetHave(false)) { it.copy(undoes = "2") }
            world.by("me", "Bread", SetHave(true)) { it.copy(redoes = "2") }
            world.play("5 Milk>-; 6 ->Milk U6; 6 Milk>- U3; 7 ->Milk U6")
            world.stacks().undo.map { it.id } shouldBe listOf("3", "2")
        }

        test("H1: a rename that stands again under a late Undo of my other phone goes right above the add") {
            val world = World(MILK, "Bread").play("1 ->Milk; 2 Milk>Tea; 2 Tea>Mine")
            world.by("me", "Bread", SetHave(true))
            world.play("2 Milk>- U2; 2 ->Milk R2")
            world.by("me", "Bread", SetHave(false))
            world.play("2 Mine>Tea U4")
            world.stacks().undo.map { it.id } shouldBe listOf("5", "2", "3", "8")
        }

        // trace: M3-11.1.3.1.1 SYNC-04.1 ITEM-06.2
        test("H1: a rename that stands again goes below my newer changes, of this item and of another") {
            val years = "1 ->Milk; 2 Milk>Milk/1970; 2 Milk>- U2; 2 ->Milk R2"
            val names = "1 ->Milk; 2 Milk>Tea; 2 Tea>Mine; 2 Milk>- U2; 2 ->Milk R2; 6 Milk>Milk+"
            for ((before, after, undo) in listOf(
                Triple(years, "6 Milk>Rye; 2 Milk/1970>Milk U3", "2, 6, 7"),
                Triple(names, "2 Mine>Tea U4", "2, 3, 7, 8"),
            )) {
                val world = World(MILK, "Bread").play(before)
                world.by("me", "Bread", SetHave(true))
                world.play(after)
                withClue(before) { world.stacks().undo.joinToString { it.id } shouldBe undo }
            }
        }

        test("H1: a rename in conflict that stands again goes above an older one that does") {
            val twice = "2 Milk>- U2; 2 ->Milk R2"
            val world = World().play("1 ->Milk; 2 Milk>Rye; $twice; 2 Rye>Oat; 2 Oat>Milk; $twice; 2 Milk>Oat U7")
            world
                .stacks()
                .undo
                .map { it.id }
                .distinct() shouldBe listOf("2", "3", "6")
        }

        test("H1: a rename that stands again goes below another item that I added since") {
            val world = World().play("1 ->Milk; 2 Milk>Tea; 2 Tea>Mine; 2 Milk>- U2; 2 ->Milk R2")
            world.by("me", "Bread", Add(world.values(MILK)))
            world.play("2 Mine>Tea U4")
            world.stacks().undo.map { it.id } shouldBe listOf("2", "3", "7")
        }

        test("H1: a rename that stands again goes below a change of another item in conflict that I redid since") {
            val (bread, oat, soy) = listOf("Bread", "Oat", "Soy").map(::ItemFields)
            val world = World(MILK, "Bread").play("1 ->Milk")
            world.by(ANNA, "Bread", Edit(bread, oat))
            world.by("me", "Bread", Edit(bread, soy), seen = 2)
            world.play("2 Milk>Rye; 2 Rye>Tea; 2 Milk>- U2; 2 ->Milk R2")
            val (other, before) = ConflictHalf.Other to ConflictHalf.Before
            world.by("me", "Bread", Edit(soy, oat)) { it.copy(undoes = "4", half = other) }
            world.by("me", "Bread", Edit(oat, bread)) { it.copy(undoes = "4", half = before) }
            world.by("me", "Bread", Edit(bread, oat)) { it.copy(redoes = "4", half = before) }
            world.by("me", "Bread", Edit(oat, soy)) { it.copy(redoes = "4", half = other) }
            world.play("2 Tea>Rye U6")
            world.stacks().undo.map { it.id } shouldBe listOf("2", "5", "4", "4")
        }

        test("H1: a tick that stands again goes above an older rename that does, and below one that I redid since") {
            val ticks = "2 Milk>Milk+; 5 Milk+>Milk; 2 Milk>- U2; 2 ->Milk R2"
            for ((names, late, undo) in listOf(
                Triple("2 Milk>Rye; 3 Rye>Tea", "4 Tea>Rye U4", "2, 3, 5"),
                Triple("2 Milk>Rye; 2 Milk>Tea", "3 Rye>Milk U3; 9 Milk>Rye R3", "2, 5, 3"),
            )) {
                val history = "1 ->Milk; $names; $ticks; $late; 6 Milk>Milk+ U6"
                val world = World().play(history)
                withClue(history) { world.stacks().undo.joinToString { it.id } shouldBe undo }
            }
        }

        test("H1: she put the item back, and my add is not mine to undo: what stands again goes above what is older") {
            val world = World(MILK, "Bread")
            world.by("me", "Bread", SetHave(true))
            world.play("2 ->Milk; 3 Milk>Tea; 3 Milk>- U3; Anna ->Tea; 4 Tea>Mine; 4 Mine>Tea U7")
            world.stacks().undo.map { it.id } shouldBe listOf("2", "4")
        }

        test("H1: the same when the Undo is of a newer tick than the one that stands again: Bread is between them") {
            val world = World(MILK, "Bread").play("1 ->Milk; 2 Milk>Milk+")
            world.by("me", "Bread", SetHave(true))
            world.play("3 Milk+>Milk; 2 Milk>- U2; Anna ->Milk; 5 Milk>Milk+ U5")
            world.stacks().undo.map { it.id } shouldBe listOf("3", "4")
        }

        test("H1: both my phones wrote the same name: the rename that the undone one was made on stands again") {
            val history = "1 ->Milk; 2 Milk>Oat; 2 Oat>Tea; 2 Milk>Oat/1980; 2 Milk>- U2; 2 ->Milk R2; 2 Tea>Oat U4"
            World()
                .play(history)
                .stacks()
                .undo
                .map { it.id } shouldBe listOf("2", "3")
        }

        test("H2: a rename in conflict that stands again has no Redo left of the step that was undone") {
            val before = "1 ->Milk; 2 Milk>Rye; 2 Milk>Tea/1980; 2 Tea/1980>Oat/1980; 4 Tea/1980>Rye/1980 U4 Other"
            val world = World().play("$before; 2 Milk>- U2; 2 ->Milk R2; 2 Oat/1980>Tea/1980 U5")
            world.stacks().redo.map { it.id } shouldBe listOf("5")
            world.play("9 Tea/1980>Rye/1980 U4 Other") // once more: the Undo from before that is not back with it
            world.stacks().redo.map { it.id } shouldBe listOf("5", "4")
        }

        test("H2: my other phone undoes and redoes a rename below the Redo of the add: its Redo is the last entry") {
            val world = World().play("1 ->Milk; 2 Milk>Rye; 2 Milk>- U2; 2 ->Milk R2; 2 Rye>Milk U3; 2 Milk>Rye R3")
            world.stacks().undo.map { it.id to it.last.id } shouldBe listOf("2" to "5", "3" to "7")
        }

        test("H4: a late Undo in one item leaves what my Undo of the add of another took off") {
            val world = World(MILK, "Bread").play("1 ->Milk; 2 Milk>Tea")
            val (bread, tea, rye) = listOf("Bread", "Tea", "Rye").map(::ItemFields)
            world.by("me", "Bread", Edit(bread, tea), seen = 2)
            world.by("me", "Bread", Edit(tea, rye), seen = 2)
            world.play("2 Milk>- U2; 2 ->Milk R2")
            world.by("me", "Bread", Edit(rye, tea), seen = 2) { it.copy(undoes = "5") }
            world.stacks().undo.map { it.id } shouldBe listOf("4", "2")
        }

        // trace: M3-11.1.3.1.1 ITEM-07.1
        test("H2: my add that came back with an Undo of a removal has that as its last entry, and can be redone") {
            val world = World().play("1 ->Milk; 2 Milk>-; 2 ->Milk U3; 2 Milk>- U2; 3 ->Milk U3")
            world.stacks().undo.map { it.id to it.last.id } shouldBe listOf("2" to "6")
            world.all() shouldBe listOf("(removed)")
            world.all(undo = false) shouldBe listOf(MILK, "(removed)")
        }

        // trace: M3-11.1.3.1.1 ITEM-06.4
        test("H4: my late Undo of the add took off two renames in conflict: nothing is left, so Undo is off") {
            val world = World().play("1 ->Milk; 2 Milk>Rye; 2 Milk>Tea; 2 Milk>- U2")
            world.stacks().offered.undo shouldBe false
        }

        test("H4: my other phone had put the old name back over hers: undoing all once more shows only hers") {
            val world = World().play("1 ->Milk; Anna Milk>Oat; 3 Oat>Milk; 2 Milk>- U2")
            repeat(2) { world.all(undo = it == 0) }
            world.all() shouldBe listOf("Oat")
        }

        test("H5: my late Undo of an add of one item leaves the steps of another") {
            val world = World(MILK, "Bread")
            world.by("me", "Bread", Edit(ItemFields("Bread"), ItemFields("Rye")))
            world.play("1 ->Milk; 3 Milk>Oat; 3 Milk>- U3")
            world.all() shouldBe listOf("(removed)")
            world.values("Bread").fields.name shouldBe "Bread"
        }
    })

/** Apart, so that PIT runs the quick tests above on a mutant without these random histories (#1770). */
class UndoneAddRandomTest :
    FunSpec({
        // She writes after my add, then the entries of two phones that saw only that add land in turn.
        // Where I had replaced her name or year unseen, the last step is to the value from before both.
        // My values are never hers here: the same ones from her and both my phones are M3-11.1.3.1.4.
        test("random: Undo all ends without the item, or on her values or the old if she wrote it, each time") {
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
                    val (item, milk) = ends.first()[MILK] to ItemFields(MILK)
                    item?.have shouldBe hers?.have
                    for (field in ItemField.entries) {
                        val either = listOf(hers?.fields?.get(field), milk[field])
                        either shouldContain item?.fields?.get(field)
                    }
                }
            }
        }
    })
