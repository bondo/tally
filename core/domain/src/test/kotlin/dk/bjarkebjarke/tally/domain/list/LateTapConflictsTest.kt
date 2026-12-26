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

/** A late Undo or Redo of mine that replaced something of the others unseen; histories as in [TapCase]. */
class LateTapConflictsTest :
    FunSpec({
        listOf(
            TapCase(
                "H5: offline I undo an earlier change and redo it: the next Undo shows her name and stops there",
                "2 Milk>Mine; Anna Mine>Oat; 2 Mine>Milk U2; 2 Milk>Mine R2",
                "Oat",
                "Mine",
            ),
            TapCase(
                "H5: my late Undo lands on the name that it took back, which she had written again: that is shown",
                "2 Milk>Mine; Anna Mine>Oat; Anna Oat>Mine; 2 Mine>Milk U2",
                "Mine",
                "Mine",
            ),
            TapCase(
                "H5: my early Undo of a conflict lands on a newer name of hers: the next Undo shows that one only",
                "Anna Milk>Oat; 1 Milk>Mine/1980; Anna Mine>Soy; 1 Mine/1980>Milk U3",
                "Soy",
            ),
            TapCase(
                "H5: a late Undo of an add takes away what she wrote: the item comes back as she left it",
                "1 ->Milk; Anna Milk>Oat; Anna Oat>Oat+; 2 Milk>- U2",
                "Oat+",
                "Milk",
            ),
            TapCase(
                "H5: the same when she had ticked it and taken that back: it comes back too",
                "1 ->Milk; Anna Milk>Milk+; Anna Milk+>Milk; 2 Milk>- U2",
                "Milk",
                "Milk",
            ),
            TapCase(
                "H5: a late Redo of an add after such an Undo: her name is shown, and the add is not taken back",
                "1 ->Milk; Anna Milk>Oat; 2 Milk>- U2; 2 ->Milk R2",
                "Oat",
                "Milk",
            ),
            TapCase(
                "H5: a late Redo of a removal takes away her name: the item comes back with it",
                "1 Milk>-; 2 ->Milk U2; Anna Milk>Oat; 3 Milk>- R2",
                "Oat",
                "-",
            ),
            TapCase(
                "H5: the same, and I undo that offline too",
                "1 Milk>-; 2 ->Milk U2; Anna Milk>Oat; 3 Milk>- R2; 3 ->Milk U2",
                "Oat",
                "-",
            ),
            TapCase(
                "H5: she wrote again before my late Redo of the removal, my other phone shows her older name: " +
                    "the next Undo shows her last",
                "Anna Milk>Oat; 1 Milk>-; 1 ->Milk U3; Anna Milk>Soy; 1 Milk>- R3; 2 ->Oat U3 Other",
                "Soy",
                "-",
            ),
            TapCase(
                "H5: she put the removed item back herself before my late Redo and Undo: Redo removes it again",
                "Anna Milk>Milk+; 1 Milk>-; Anna ->Rye+; 1 Rye+>- R3; 1 ->Milk U3",
                "Rye, Rye+",
                "-",
            ),
            TapCase(
                "H5: offline I undo a rename and the add, she had renamed it too: it comes back with her name",
                "1 ->Milk; 2 Milk>Mine; Anna Mine>Oat; 3 Mine>Milk U3; 3 Milk>- U2",
                "Oat",
                "Mine",
            ),
        ).forEach { case ->
            test(case.name) { case.check() }
        }

        test("H9: her log is gone after an Undo showed what my late Undo replaced: the steps are the same") {
            val world = World().play("2 Milk>Mine; Anna Mine>Oat; 2 Mine>Milk U2")
            world.tap()
            val steps = { with(world.stacks()) { undo.map { it.half to it.change } to redo.map { it.change } } }
            val before = steps()
            world.annas.clear()
            steps() shouldBe before
            before.second.size shouldBe 2
        }

        test("H5: a late Undo replaced her name: the step names who wrote that, and is the change that Undo took") {
            val world = World().play("2 Milk>Mine; Anna Mine>Oat; 2 Mine>Milk U2")
            world.stacks().undo.map { Triple(it.id, it.half, it.by) } shouldBe
                listOf(Triple("4", ConflictHalf.Other, setOf(ANNA)))
            History.stacks(world.mine).undo shouldBe emptyList() // nobody has looked
        }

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
                    world.all(undo = false)
                    if (stacks.redo.isEmpty()) world.state() shouldBe last
                }
            }
            shown shouldBeGreaterThan 100
        }
    })
