package dk.bjarkebjarke.tally.domain.list

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlin.random.Random

// trace: M3-11.1.3 SYNC-04.1 SYNC-04.2 SYNC-04.3 SYNC-04.4 SYNC-04.5 SYNC-04.6

private const val ANNA = "anna"
private const val MILK = "Milk"

/** Each a name, and under it a [TapCase]: its history => what Undo all shows | where Redo all ends. */
private const val CASES = """
H5: offline I undo an earlier change and redo it: the next Undo shows her name and stops there
  2 Milk>Mine; Anna Mine>Oat; 2 Mine>Milk U2; 2 Milk>Mine R2 => Oat | Mine
H5: my late Undo lands on the name that it took back, which she had written again: that is shown
  2 Milk>Mine; Anna Mine>Oat; Anna Oat>Mine; 2 Mine>Milk U2 => Mine | Mine
H5: my early Undo of a conflict lands on a newer name of hers: the next Undo shows that one only
  Anna Milk>Oat; 1 Milk>Mine/1980; Anna Mine>Soy; 1 Mine/1980>Milk U3 => Soy | Mine/1980
H5: a late Undo of an add takes away what she wrote: the item comes back as she left it
  1 ->Milk; Anna Milk>Oat; Anna Oat>Oat+; 2 Milk>- U2 => Oat+ | Milk
H5: the same when she had ticked it and taken that back: it comes back too
  1 ->Milk; Anna Milk>Milk+; Anna Milk+>Milk; 2 Milk>- U2 => Milk | Milk
H5: a late Redo of an add after such an Undo: her name is shown, and the add is not taken back
  1 ->Milk; Anna Milk>Oat; 2 Milk>- U2; 2 ->Milk R2 => Oat | Milk
H5: a late Redo of a removal takes away her name: the item comes back with it
  1 Milk>-; 2 ->Milk U2; Anna Milk>Oat; 3 Milk>- R2 => Oat | -
H5: the same, and I undo that offline too
  1 Milk>-; 2 ->Milk U2; Anna Milk>Oat; 3 Milk>- R2; 3 ->Milk U2 => Oat | -
H5: my late Redo of a removal replaced her newer name, my other phone shows the older: then her newer is shown
  Anna Milk>Oat; 1 Milk>-; 1 ->Milk U3; Anna Milk>Soy; 1 Milk>- R3; 2 ->Oat U3 Other => Soy | -
H5: she put the removed item back herself before my late Redo and Undo: Redo removes it again
  Anna Milk>Milk+; 1 Milk>-; Anna ->Rye+; 1 Rye+>- R3; 1 ->Milk U3 => Rye, Rye+ | -
H5: offline I edit an item that I added and undo both, she had renamed it: it comes back with that
  1 ->Milk; Anna Milk>Oat; 2 Milk>Mine; 2 Mine>Milk U4; 2 Milk>- U2 => Oat, Milk | Mine
H5: offline I undo a rename and the add, she had renamed it too: it comes back with her name
  1 ->Milk; 2 Milk>Mine; Anna Mine>Oat; 3 Mine>Milk U3; 3 Milk>- U2 => Oat | Mine
H5: the same with a year of mine: that is taken back after a Redo too
  1 ->Milk; 2 Milk>Mine/1979; Anna Mine/1979>Oat/1979; 3 Mine/1979>Milk U3; 3 Milk>- U2 => Oat | Mine/1979
H5: my late Undo and Redo each replaced something of hers: one Undo each shows them
  1 Milk>Mine/1985; Anna Mine/1985>Mine/1979; 1 Mine/1985>Milk U2; Anna Milk>Soy; 1 Milk>Mine/1985 R2 => Soy/1985, Soy/1979 | Mine/1985
H4: my late Undo lands on the value that it writes: what an older one replaced is gone
  1 Milk>Mine; 2 Mine>Milk U2; Anna Milk>Soy; 2 Milk>Mine R2; Anna Mine>Milk; 5 Mine>Milk U2 => Milk | Mine
H5: she took my year off before my late Undo: after a Redo, Undo takes it off again
  1 Milk>Mine/1980; Anna Mine/1980>Oat; 1 Mine/1980>Milk U2 => Oat | Mine/1980
H4: the same, and she writes her name once more after my late Undo
  1 Milk>Mine/1980; Anna Mine/1980>Oat; 1 Mine/1980>Milk U2; Anna Milk>Oat => Oat | Oat/1980
H4: she wrote again before a Redo and Undo of mine that knew only her first version: her year stays
  Anna Milk>Oat/1979; 1 Milk>Mine/1980; 1 Mine/1980>Milk U3; Anna Milk>Soy/1979; 4 Milk>Mine/1980 R3; 4 Mine/1980>Oat/1979 U3 Other => Soy/1979 | Mine/1980
H5: both my phones rename an item that I added, and I undo one name and the add: nobody else wrote it, so it stays off
  1 ->Milk; 2 Milk>Rye; 2 Milk>Mine; 2 Rye>Milk U3; 2 Milk>- U2 => - | Rye
H5: the same, but she renamed the item too: it comes back
  1 ->Milk; Anna Milk>Soy; 3 Soy>Rye; 2 Milk>Mine; 2 Mine>Milk U5; 2 Milk>- U2 => Rye, Soy | Mine
H2: both my phones undo it, the second after she had renamed it again: that name is shown
  1 Milk>Mine; 2 Mine>Milk U2; Anna Milk>Oat; 2 Mine>Milk U2 => Oat | Milk
H5: she put the item that I had taken off back herself, my rename lands on that: her name is shown
  1 ->Milk; 2 Milk>- U2; Anna ->Oat; 3 Milk>Rye => Oat, Milk | Rye
H5: a late Undo of the add under two edits of mine: her name is shown, though I had written the same as one of them
  1 ->Milk; 2 Milk>Rye/1980; Anna Rye/1980>Soy/1979; 2 Milk>Rye; 3 Rye/1980>Milk U3; 3 Milk>- U2 => Milk/1979, Soy/1979, Milk/1979 | Rye/1980
H5: an Undo of the step of a late Undo that names no half shows hers too
  1 Milk>Mine; Anna Mine>Oat; 2 Mine>Milk U2; 4 Milk>Oat U4 => Oat | Mine
H5: both my phones rename it unseen, one of them then shows her name: undoing all ends the same twice
  Anna Milk>Oat; 1 Milk>B/1970; 1 Milk>Mine/1980; 3 B/1970>Oat/1970 U3 Other => Oat/1970, Milk | Mine/1980
"""

/** A late Undo or Redo of mine that replaced something of the others unseen. */
class LateTapConflictsTest :
    FunSpec({
        for ((name, case) in CASES.trim().lines().chunked(2)) {
            val (history, shown, mine) = case.trim().split(" => ", " | ")
            test(name) { TapCase(name, history, shown, mine).check() }
        }

        test("H5: a late Undo of my add took her name away: Undo and Redo walk back and forth over it") {
            val world = World().play("1 ->Milk; 2 Milk>Mine; Anna Mine>Oat; 3 Mine>Milk U3; 3 Milk>- U2")
            repeat(2) {
                world.tap()
                world.text() shouldBe "Oat"
                world.tap(undo = false)
                world.text() shouldBe "-"
                History.stacks(world.mine).next(redo = false)?.half shouldBe ConflictHalf.Other // nobody has looked
            }
            world.all(undo = false) shouldBe listOf(MILK, "Mine")
        }

        test("H5: she put my old name back before my late Undos of the edit and the add: Redo removes the item again") {
            for (again in listOf(false, true)) {
                val world = World().play("1 ->Milk; 2 Milk>Mine; Anna Mine>Milk; 3 Mine>Milk U3; 3 Milk>- U2")
                world.all() shouldBe listOf(MILK)
                if (again) world.play("6 ->Milk U5 Other") // my other phone undoes it too: that counts once (H2)
                for (text in listOf("-", MILK, "Mine")) {
                    world.tap(undo = false)
                    world.text() shouldBe text
                }
                world.stacks().offered.redo shouldBe false
            }
        }

        // The second Undo all takes the same steps, and none that says that nothing was left.
        test("H5: Undo all, Redo all and Undo all again: a later change stays above the one that it was made on") {
            for ((history, names) in listOf(
                "1 ->Milk; Anna Milk>Oat; 2 Milk>Rye; 2 Rye>Mine; 2 Mine>Rye U5; 2 Rye>Milk U4; 2 Milk>- U2" to
                    listOf("Rye", "Oat", MILK),
                "1 ->Milk; Anna Milk>Oat; 2 Milk>Milk+; 2 Milk+>Milk U4; 2 Milk>- U2" to listOf("Oat", "Oat"),
                "1 ->Milk; Anna Milk>Oat/1979; 2 Milk>Rye; 2 Rye>B; 2 Milk>- U2" to listOf("B", "Rye", "Oat", MILK),
                "Anna Milk>Oat/1979; 1 Milk>Mine; Anna Mine/1979>Oat; 1 Mine>Milk U3" to listOf("Oat"),
            )) {
                val world = World().play(history)
                world.all()
                world.all(undo = false)
                world.all() shouldBe names
            }
        }

        test("H4: her name is dropped from two steps of the same Redo, one of them shows her year all the same") {
            val redo = "Anna Milk>Rye; 1 Milk>-; 1 ->Milk U3; Anna Milk>Milk/1979; 4 Milk>- R3"
            val world = World().play("$redo; 4 ->Milk U3; Anna Milk>Milk/1980")
            world.all() shouldBe listOf("${StepPlan.ChangedSince}", "Rye")
            world.text() shouldBe "Rye/1980"
        }

        test("H4: what my late Undo replaced on one item changes no step of another") {
            val world = World(MILK, "Bread")
            world.by("me", "Bread", HistoryChange.Edit(ItemFields("Bread"), ItemFields("Bun")))
            world.by(ANNA, "Bread", HistoryChange.Edit(ItemFields("Bun"), ItemFields("Rye")))
            world.by("me", "Bread", HistoryChange.Edit(ItemFields("Bun"), ItemFields("Rolls")), 2)
            world.play("4 Milk>Mine; Anna Mine>Oat; 5 Mine>Milk U5")
            repeat(3) { world.tap() }
            world.values("Bread").fields.name shouldBe "Bun"
        }

        test(
            "H9: the step of a late Undo names who wrote what that replaced, and stays the same when her log is gone",
        ) {
            val world = World().play("2 Milk>Mine; Anna Mine>Oat; 2 Mine>Milk U2")
            History.stacks(world.mine).undo shouldBe emptyList() // nobody has looked
            world.stacks().undo.map { Triple(it.id, it.half, it.by) } shouldBe
                listOf(Triple("4", ConflictHalf.Other, setOf(ANNA)))
            world.tap()
            val steps = { with(world.stacks()) { undo.map { it.half to it.change } to redo.map { it.change } } }
            val before = steps()
            world.annas.clear()
            steps() shouldBe before
            before.second.size shouldBe 2
        }
    })

/** Apart, so that PIT runs the quick tests above on a mutant without these random histories (#1770). */
class LateTapRandomTest :
    FunSpec({
        // My phone is offline from the start: its changes, Undos and Redos land in between Anna's. Her names are never
        // mine. World.tap checks that no step writes what she wrote since.
        test(
            "random: undoing all shows her last name that any write of mine replaced unseen; redoing all undoes that",
        ) {
            var shown = 0
            checkAll(1000, Arb.long()) { seed ->
                val (rnd, world) = Random(seed) to World()
                val ids = mutableMapOf<String?, String>()
                var hers: String? = null // her name, while it is on the list
                var lost: String? = null // her name that a write of mine replaced, till she writes one again
                for (next in offlinePhone(rnd).mine) {
                    val now = world.items[MILK]?.fields
                    val new = now?.copy(name = listOf("Oat", "Soy", "Rice").random(rnd))?.takeIf { it != now }
                    if (now != null && new != null && rnd.nextBoolean()) {
                        world.by(ANNA, MILK, HistoryChange.Edit(now, new))
                        hers = new.name
                        lost = null
                    }
                    ids[next.id] = world.offline(next.change, ids[next.undoes], ids[next.redoes])
                    if (ItemField.Name in written(next.change)) {
                        lost = hers ?: lost
                        hers = null
                    }
                }
                val (last, stacks) = world.state() to world.stacks()
                withClue("${world.mine} ${world.annas}") {
                    val names = world.all()
                    if (lost != null) names shouldContain lost.also { shown++ }
                    val first = world.state()
                    world.all(undo = false)
                    if (stacks.redo.isEmpty()) world.state() shouldBe last
                    world.all()
                    world.state() shouldBe first
                }
            }
            shown shouldBeGreaterThan 100
        }
    })
