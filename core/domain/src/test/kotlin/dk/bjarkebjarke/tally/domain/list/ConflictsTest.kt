package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.HistoryChange.Add
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Edit
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Remove
import dk.bjarkebjarke.tally.domain.list.HistoryChange.SetHave
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlin.random.Random

// trace: M3-11 SYNC-04.1 SYNC-04.2 SYNC-04.3 SYNC-04.4 SYNC-04.5 SYNC-04.6

private const val OAT = "Oat milk"
private const val SKIMMED = "Skimmed"
private const val GONE = "(removed)"

private fun rename(
    from: String,
    to: String,
) = Edit(ItemFields(from), ItemFields(to))

/** Milk as my phone saw it, for a removal of mine or its Undo. */
private val SEEN = ItemValues(ItemFields(MILK), false, time(0))

/** The clock before anyone wrote: what a phone that has been offline from the start has seen. */
private const val START = 1

/** Taps Undo (or Redo) till the button is off: the name on the list after each tap, or why nothing was written. */
private fun World.all(undo: Boolean = true): List<String> =
    generateSequence { tap(undo) }
        .map { if (it is StepPlan.Write) items[MILK]?.name ?: GONE else "$it" }
        .toList()

/** My phone's own change, made offline from the start. */
private fun World.offline(
    change: HistoryChange,
    undoes: String? = null,
) = by(ME, MILK, change, START) { it.copy(undoes = undoes) }.id

class ConflictsTest :
    FunSpec({
        test("H3: two offline renames after one of hers: Undo shows her name once, then the one before both") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            world.offline(rename(MILK, SKIMMED))
            world.offline(rename(SKIMMED, "Skimmed milk"))
            world.tap()
            world.items.getValue(MILK).name shouldBe SKIMMED
            world.stacks().undo.map { it.half to it.by } shouldBe
                listOf(ConflictHalf.Before to emptySet(), ConflictHalf.Other to setOf(ANNA))
            world.all() shouldBe listOf(OAT, MILK)
            world.all(undo = false) shouldBe listOf(OAT, SKIMMED, "Skimmed milk")
            world.all() shouldBe listOf(SKIMMED, OAT, MILK)
        }

        // H5: an Undo or Redo made before my phone saw her name does not use it up.
        test("H5: offline I rename and undo that: the next Undo shows her name, then the one before both") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            val mine = world.offline(rename(MILK, SKIMMED))
            world.offline(rename(SKIMMED, MILK), undoes = mine)
            world.all() shouldBe listOf(OAT, MILK)
            world.all(undo = false) shouldBe listOf(OAT, MILK, SKIMMED)
            world.all() shouldBe listOf(OAT, MILK)
        }

        test("H5: offline I remove the item and undo that: the next Undo shows her name") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            val mine = world.offline(Remove(SEEN, mine = false))
            world.offline(Add(SEEN), undoes = mine)
            world.all() shouldBe listOf(OAT)
            world.all(undo = false) shouldBe listOf(MILK, GONE)
            world.all() shouldBe listOf(OAT)
        }

        test("H5: offline I undo an earlier change and redo it: the next Undo shows her name and stops there") {
            val world = World()
            val mine = world.by(ME, MILK, rename(MILK, SKIMMED)).id
            val seen = world.clock
            world.by(ANNA, MILK, rename(SKIMMED, OAT))
            world.by(ME, MILK, rename(SKIMMED, MILK), seen) { it.copy(undoes = mine) }
            val late = world.stacks()
            world.by(ME, MILK, rename(MILK, SKIMMED), seen) { it.copy(redoes = mine) }
            world.all() shouldBe listOf(OAT)
            world.all(undo = false) shouldBe listOf(SKIMMED)
            // The Undo alone: her name is one more Undo away, my own one Redo.
            listOf(late.undo, late.redo).map { steps -> steps.map { it.by } } shouldBe
                listOf(listOf(setOf(ANNA)), listOf(emptySet()))
        }

        test("I remove an item she renamed and ticked unseen: Undo brings it back as she left it") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            world.by(ANNA, MILK, SetHave(true))
            world.offline(Remove(SEEN, mine = false))
            world.stacks().undo.map { it.half to it.by } shouldBe listOf(ConflictHalf.Other to setOf(ANNA))
            world.all() shouldBe listOf(OAT)
            world.values(MILK) shouldBe ItemValues(ItemFields(OAT), true, time(0))
            world.all(undo = false) shouldBe listOf(GONE)
        }

        test("only her tick is unseen: a removal and its Undo do not lose it") {
            for (undone in listOf(false, true)) {
                val world = World()
                world.by(ANNA, MILK, SetHave(true))
                val mine = world.offline(Remove(SEEN, mine = false))
                if (undone) world.offline(Add(SEEN), undoes = mine)
                world.all() shouldBe listOf(MILK)
                world.values(MILK).have shouldBe true
            }
        }

        test("no conflict: we wrote the same name, I had seen hers, or hers has no entry (an older version)") {
            val same = World()
            same.by(ANNA, MILK, rename(MILK, SKIMMED))
            same.offline(rename(MILK, SKIMMED))
            same.all() shouldBe listOf(MILK)
            val seen = World()
            seen.by(ANNA, MILK, rename(MILK, OAT))
            seen.by(ME, MILK, rename(OAT, SKIMMED))
            seen.all() shouldBe listOf(OAT)
            val old = World()
            old.annas -= old.by(ANNA, MILK, rename(MILK, OAT))
            old.offline(rename(MILK, SKIMMED))
            old.stacks().undo.map { it.half } shouldBe listOf(null)
            old.all() shouldBe listOf(MILK)
        }

        test("what she wrote after my change stops both steps, and only of the fields she wrote") {
            val world = World()
            world.by(ANNA, MILK, Edit(ItemFields(MILK), ItemFields(OAT, 1979)))
            world.offline(Edit(ItemFields(MILK), ItemFields(SKIMMED, 1980, 2003)))
            world.by(ANNA, MILK, rename(SKIMMED, "Soy milk"))
            world.tap()
            world.values(MILK).fields shouldBe ItemFields("Soy milk", 1979, 2003)
            world.tap() shouldBe StepPlan.ChangedSince // her first name is not put over her second one
            world.tap()
            world.values(MILK).fields shouldBe ItemFields("Soy milk")
            world.tap() shouldBe null
            world.all(undo = false)
            world.values(MILK).fields shouldBe ItemFields("Soy milk", 1980, 2003)
        }

        test("my other phone's unseen name is shown once, then its own step is undone; the same name counts once") {
            for ((name, shown) in listOf(OAT to listOf(OAT, MILK), SKIMMED to listOf(MILK))) {
                val world = World()
                world.offline(rename(MILK, name))
                world.offline(rename(MILK, SKIMMED))
                world
                    .stacks()
                    .undo
                    .map { it.by }
                    .toSet() shouldBe setOf(emptySet())
                world.all() shouldBe shown
            }
        }

        test("two phones tap Undo at once: her name is shown, and one more Undo gives the one before both") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            val mine = world.offline(rename(MILK, SKIMMED))
            val seen = world.clock
            for (half in List(2) { ConflictHalf.Other }) {
                world.by(ME, MILK, rename(SKIMMED, OAT), seen) { it.copy(undoes = mine, half = half) }
            }
            world.all() shouldBe listOf(MILK)
        }

        // H9: her log goes with her, mine keeps what I did about her version.
        test("her log is gone after an Undo showed her version: the steps are the same from my log alone") {
            for (change in listOf(rename(MILK, SKIMMED), Remove(SEEN, mine = false))) {
                val world = World()
                world.by(ANNA, MILK, rename(MILK, OAT))
                world.offline(change)
                world.tap()
                val steps = { with(world.stacks()) { undo.map { it.half to it.change } to redo.map { it.change } } }
                val before = steps()
                world.annas.clear()
                steps() shouldBe before
            }
        }

        test(
            "only a part of the logs is gone after an Undo showed both: the next Undo still gives the name before both",
        ) {
            val world = World()
            val name = world.by(ANNA, MILK, rename(MILK, OAT))
            world.by(ANNA, MILK, Edit(ItemFields(OAT), ItemFields(OAT, 1979)))
            world.offline(Edit(ItemFields(MILK), ItemFields(SKIMMED, 1980)))
            world.tap()
            world.values(MILK).fields shouldBe ItemFields(OAT, 1979)
            world.annas -= name
            world.all() shouldBe listOf(MILK)
        }

        test("her tick, shown by an Undo of its own, can be redone when her log is gone") {
            val world = World()
            world.by(ANNA, MILK, SetHave(true))
            world.offline(Add(SEEN), undoes = world.offline(Remove(SEEN, mine = false)))
            world.all() shouldBe listOf(MILK)
            world.annas.clear()
            world.stacks().redo.map { it.change } shouldBe listOf(Add(SEEN), SetHave(true))
        }

        test("an Undo that was to show her name lands on a newer one: the next Undo shows that") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            val seen = world.clock
            world.by(ANNA, MILK, rename(OAT, "Soy milk"))
            val mine = world.offline(rename(MILK, SKIMMED))
            world.by(ME, MILK, rename(SKIMMED, OAT), seen) { it.copy(undoes = mine, half = ConflictHalf.Other) }
            val shown = world.stacks()
            shown.undo.map { it.half } shouldBe listOf(ConflictHalf.Before, ConflictHalf.Other)
            shown.undo.last().change shouldBe rename("Soy milk", OAT)
            shown.redo.map { it.half to it.change } shouldBe listOf(null to rename(SKIMMED, OAT))
            world.by(ME, MILK, rename(OAT, SKIMMED), seen) { it.copy(redoes = mine, half = ConflictHalf.Other) }
            world.stacks().redo shouldBe emptyList()
            world.all() shouldBe listOf("Soy milk", MILK)
        }

        test("she wrote the name that my late Undo took back: my Redo of it is not undone over hers") {
            val world = World()
            val mine = world.by(ME, MILK, rename(MILK, SKIMMED)).id
            val seen = world.clock
            world.by(ANNA, MILK, rename(SKIMMED, OAT))
            world.by(ANNA, MILK, rename(OAT, SKIMMED))
            world.by(ME, MILK, rename(SKIMMED, MILK), seen) { it.copy(undoes = mine) }
            world.stacks().undo.map { it.by } shouldBe listOf(setOf(ANNA))
            world.by(ME, MILK, rename(MILK, SKIMMED), seen) { it.copy(redoes = mine) }
            world.all() shouldBe emptyList()
        }

        test("nobody looked for a conflict: none is found, and each change is one step") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            val mine = world.offline(rename(MILK, SKIMMED))
            History.stacks(world.mine).undo shouldBe listOf(HistoryStep(mine, world.mine.last()))
        }

        // My phone is offline from the start: its changes, Undos and Redos land in between Anna's. World.tap checks
        // that no Undo writes what she wrote since, and the counts.
        test("random: undoing all shows her last name that a write of mine replaced unseen") {
            var shown = 0
            checkAll(500, Arb.long()) { seed ->
                val rnd = Random(seed)
                val phone = World()
                repeat(6) {
                    if (rnd.nextInt(3) == 0) phone.randomChange(ME, rnd) else phone.tap(undo = rnd.nextInt(3) > 0)
                }
                val queue = ArrayDeque(phone.mine)
                val world = World()
                val ids = mutableMapOf<String, String>()
                var hers: String? = null // her name, while it is on the list
                var lost: String? = null // her name that a write of mine replaced, till she writes one again
                while (queue.isNotEmpty()) {
                    val name = world.items[MILK]?.name
                    val new = "ABC".random(rnd).toString()
                    if (rnd.nextBoolean() && name != null && name != new) {
                        world.by(ANNA, MILK, rename(name, new))
                        hers = new
                        lost = null
                    } else {
                        val next = queue.removeFirst()
                        val (undoes, redoes) = ids[next.undoes] to ids[next.redoes]
                        ids[next.id] =
                            world
                                .by(
                                    ME,
                                    next.itemId,
                                    next.change,
                                    START,
                                ) { it.copy(undoes = undoes, redoes = redoes) }
                                .id
                        val wrote = next.itemId == MILK && ItemField.Name in written(next.change)
                        if (wrote && world.items[MILK]?.name != hers) lost = hers ?: lost
                        if (wrote) hers = null
                    }
                }
                val hersToo = mapOf(ANNA to world.annas.shuffled(rnd))
                History.stacks(world.mine.shuffled(rnd), others = hersToo) shouldBe world.stacks()
                if (lost != null && world.items[MILK]?.name != lost) {
                    withClue("${world.mine} ${world.annas}") { world.all() shouldContain lost }
                    shown++
                }
            }
            shown shouldBeGreaterThan 100
        }
    })
