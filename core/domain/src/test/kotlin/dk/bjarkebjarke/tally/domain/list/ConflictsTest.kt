package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.HistoryChange.Add
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Edit
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Remove
import dk.bjarkebjarke.tally.domain.list.HistoryChange.SetHave
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.time.Instant
import kotlin.random.Random

// trace: M3-11.1 SYNC-04.1 SYNC-04.2 SYNC-04.3 SYNC-04.5 SYNC-04.6

private const val ME = "me"
private const val ANNA = "anna"
private const val MILK = "Milk"
private const val OAT = "Oat milk"
private const val SKIMMED = "Skimmed"

private fun rename(
    from: String,
    to: String,
) = Edit(ItemFields(from), ItemFields(to))

/** The clock before anyone wrote: what a phone that has been offline from the start has seen. */
internal const val START = 1

internal fun World.name() = items[MILK]?.name ?: "(removed)"

/** Milk as my phone saw it at first, for a removal of mine and its Undo. */
private val SEEN = World().values(MILK)
private val REMOVAL = Remove(SEEN, mine = false)

/** Taps Undo (or Redo) till the button is off: the name on the list after each tap, or why nothing was written. */
internal fun World.all(undo: Boolean = true): List<String> =
    generateSequence { tap(undo) }.map { if (it is StepPlan.Write) name() else "$it" }.toList()

/** A change by a phone of mine that has been offline from the start. */
internal fun World.offline(
    change: HistoryChange,
    undoes: String? = null,
    redoes: String? = null,
) = by(ME, MILK, change, START) { it.copy(undoes = undoes, redoes = redoes) }.id

/** A phone offline from the start: some edits of the name and the year or a removal, an Undo or a Redo in between. */
private fun offlinePhone(rnd: Random): World {
    val phone = World()
    repeat(rnd.nextInt(1, 6)) {
        val now = phone.items[MILK]?.values
        val next = ItemFields("ABC".random(rnd).toString(), listOf(null, 1979).random(rnd))
        when {
            now == null || next == now.fields || rnd.nextInt(3) == 0 -> phone.tap(rnd.nextBoolean())
            rnd.nextInt(5) == 0 -> phone.offline(Remove(now, mine = false))
            else -> phone.offline(Edit(now.fields, next))
        }
    }
    return phone
}

class ConflictsTest :
    FunSpec({
        test("H3: two offline renames after one of hers: Undo shows her name once, then the one before both") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            world.offline(rename(MILK, SKIMMED))
            world.offline(rename(SKIMMED, "Skimmed milk"))
            world.tap()
            world.name() shouldBe SKIMMED
            world.stacks().undo.map { it.half to it.by } shouldBe
                listOf(ConflictHalf.Before to emptySet(), ConflictHalf.Other to setOf(ANNA))
            world.all() shouldBe listOf(OAT, MILK)
            world.all(undo = false) shouldBe listOf(OAT, SKIMMED, "Skimmed milk")
            world.all() shouldBe listOf(SKIMMED, OAT, MILK)
        }

        // An Undo or Redo made before my phone saw her name does not use it up.
        test("H5: offline I rename and undo that: the next Undo shows her name, then the one before both") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            val mine = world.offline(rename(MILK, SKIMMED))
            world.offline(rename(SKIMMED, MILK), undoes = mine)
            world.all() shouldBe listOf(OAT, MILK)
            world.all(undo = false) shouldBe listOf(OAT, MILK, SKIMMED)
            world.all() shouldBe listOf(OAT, MILK)
        }

        test("H5: her name is shown before my other phone's early Redo lands: the next Undo takes that back") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            val mine = world.offline(rename(MILK, SKIMMED))
            world.offline(rename(SKIMMED, MILK), undoes = mine)
            world.tap()
            world.name() shouldBe OAT
            world.offline(rename(MILK, SKIMMED), redoes = mine)
            world.tap()
            world.name() shouldBe MILK
        }

        // trace: M3-11.1.2 SYNC-04.1 SYNC-04.3 SYNC-04.6
        test("H5: two offline renames, undone and redone before my phone saw hers: the next Undo shows her name") {
            val world = World(MILK, "Bread")
            world.by(ANNA, MILK, rename(MILK, OAT))
            val bread = world.by(ME, "Bread", rename("Bread", "Rye"), START).id
            val milk = world.offline(rename(MILK, SKIMMED))
            world.offline(rename(SKIMMED, MILK), undoes = milk)
            world.by(ME, "Bread", rename("Rye", "Bread"), START) { it.copy(undoes = bread) }
            world.by(ME, "Bread", rename("Bread", "Rye"), START) { it.copy(redoes = bread) }
            world.offline(rename(MILK, SKIMMED), redoes = milk)
            world.all() shouldBe listOf(OAT, MILK, MILK)
        }

        // The other version is Anna's, or my other phone's: then nobody else changed anything.
        test("H5: a name and a year undone before my phone saw the other name: the year goes with the last step") {
            for (who in listOf(ANNA, ME)) {
                val world = World()
                world.by(who, MILK, rename(MILK, OAT))
                val save = Edit(ItemFields(MILK), ItemFields(SKIMMED, 1980))
                world.offline(Edit(save.after, save.before), undoes = world.offline(save))
                world.all() shouldBe listOf(OAT, MILK)
                world.all(undo = false)
                world.all()
                world.values(MILK).fields shouldBe ItemFields(MILK)
            }
        }

        test("H4: an early Undo, then both steps are dropped: a Redo that writes the year can be undone") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            val save = Edit(ItemFields(MILK), ItemFields(SKIMMED, 1980))
            world.offline(Edit(save.after, save.before), undoes = world.offline(save))
            world.by(ANNA, MILK, rename(MILK, "Soy milk"))
            world.all() shouldBe listOf("${StepPlan.ChangedSince}")
            world.tap(undo = false)
            world.values(MILK).fields shouldBe ItemFields("Soy milk", 1980)
            world.tap()
            world.values(MILK).fields shouldBe ItemFields("Soy milk")
        }

        // What my next change saw there says that the name was no longer what I left.
        test(
            "H4: a later name without an entry, which I saw and changed or removed: her earlier one is not put over it",
        ) {
            for (next in listOf(rename("Soy milk", "Rye milk"), null)) {
                val world = World()
                world.by(ANNA, MILK, rename(MILK, OAT))
                world.offline(rename(MILK, SKIMMED))
                world.annas -= world.by(ANNA, MILK, rename(SKIMMED, "Soy milk"))
                world.by(ME, MILK, next ?: HistoryChange.Remove(world.values(MILK), mine = false))
                world.tap()
                world.name() shouldBe "Soy milk"
                world.all().toSet() shouldBe setOf("${StepPlan.ChangedSince}")
                world.name() shouldBe "Soy milk"
            }
        }

        test("H4: her name was shown, then the one I had left is written without an entry: Undo leaves that alone") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            world.offline(rename(MILK, SKIMMED))
            world.tap()
            world.annas -= world.by(ANNA, MILK, rename(OAT, SKIMMED))
            world.by(ME, MILK, rename(SKIMMED, "Rye milk"))
            world.all() shouldBe listOf(SKIMMED, "${StepPlan.ChangedSince}")
            world.name() shouldBe SKIMMED
        }

        test("H4: a later name without an entry counts too when I ticked it or set its year offline before I saw it") {
            val between = listOf(HistoryChange.SetHave(true), Edit(ItemFields(SKIMMED), ItemFields(SKIMMED, 1980)))
            for (change in between) {
                val world = World()
                world.by(ANNA, MILK, rename(MILK, OAT))
                world.offline(rename(MILK, SKIMMED))
                world.annas -= world.by(ANNA, MILK, rename(SKIMMED, "Soy milk"))
                val seen = world.clock
                world.by(ME, MILK, change, seen)
                world.by(ME, MILK, rename("Soy milk", "Rye milk"), seen)
                world.all().last() shouldBe "${StepPlan.ChangedSince}"
                world.name() shouldBe "Soy milk"
            }
        }

        test("H4: only the field and the item that someone wrote without an entry lose the other version") {
            val world = World(MILK, "Bread")
            world.by(ANNA, MILK, Edit(ItemFields(MILK), ItemFields(OAT, 1979)))
            world.offline(Edit(ItemFields(MILK), ItemFields(SKIMMED, 1980)))
            world.by(ME, "Bread", rename("Bread", "Bun"), START)
            world.annas -= world.by(ANNA, "Bread", rename("Bun", "Soy bread"))
            world.by(ME, "Bread", rename("Soy bread", "Rye"))
            world.all() shouldContain OAT
            world.values(MILK).fields shouldBe ItemFields(MILK)
            world.all(undo = false)
            world.annas -= world.by(ANNA, MILK, rename(SKIMMED, "Soy milk"))
            world.by(ME, MILK, Edit(ItemFields("Soy milk", 1980), ItemFields("Rye milk", 1990)))
            val years = generateSequence { world.tap() }.map { world.values(MILK).fields.releaseYear }.toList()
            years.distinct() shouldBe listOf(1980, 1979, null)
            world.name() shouldBe "Soy milk"
        }

        test("H5: my two phones rename it at once after hers: the name that my later one had not seen hides nothing") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            world.offline(rename(MILK, SKIMMED))
            world.offline(rename(MILK, "Rye milk"))
            world.all() shouldBe listOf(SKIMMED, OAT, MILK)
        }

        test("H4: the step that shows her name was dropped: an early Redo that writes the name brings it back") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            val mine = world.offline(rename(MILK, SKIMMED))
            world.offline(rename(SKIMMED, MILK), undoes = mine)
            world.dropped += world.stacks().undo.map { it.key }
            world.tap() shouldBe null
            world.offline(rename(MILK, SKIMMED), redoes = mine)
            world.all() shouldBe listOf(OAT, MILK)
        }

        // Her year has no entry, and her tick after it hides that: the item's last write is in her log.
        test("H4: a Redo that could put on only the name: the next Undo leaves the year that is hers now") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            world.offline(Edit(ItemFields(MILK), ItemFields(SKIMMED, 1980)))
            world.all() shouldBe listOf(OAT, MILK)
            world.annas -= world.by(ANNA, MILK, Edit(ItemFields(MILK), ItemFields(MILK, 1980)))
            world.by(ANNA, MILK, HistoryChange.SetHave(true))
            world.tap(undo = false)
            world.values(MILK).fields shouldBe ItemFields(OAT, 1980)
            world.tap()
            world.values(MILK).fields shouldBe ItemFields(MILK, 1980)
        }

        // trace: M3-11.1.2 SYNC-04.2
        test("H4: the same after an early Undo, when the Redo of the whole edit puts on only the other year") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            val save = Edit(ItemFields(MILK), ItemFields(SKIMMED, 1980, 2003))
            world.offline(Edit(save.after, save.before), undoes = world.offline(save))
            world.all() shouldBe listOf(OAT, MILK)
            world.annas -= world.by(ANNA, MILK, Edit(ItemFields(MILK), ItemFields(MILK, 1980)))
            world.by(ANNA, MILK, HistoryChange.SetHave(true))
            world.all(undo = false)
            world.values(MILK).fields shouldBe ItemFields(SKIMMED, 1980, 2003)
            world.all()
            world.values(MILK).fields shouldBe ItemFields(MILK, 1980)
        }

        test("H4: her name is written again without an entry before I was shown it: no step puts the old one over it") {
            for (who in listOf(ANNA, ME)) {
                val world = World()
                world.by(ANNA, MILK, rename(MILK, OAT))
                world.offline(rename(MILK, SKIMMED))
                world.annas -= world.by(ANNA, MILK, rename(SKIMMED, OAT))
                world.by(who, MILK, HistoryChange.SetHave(true)) // hides who wrote the item last
                world.all().last() shouldBe "${StepPlan.ChangedSince}"
                world.name() shouldBe OAT
            }
        }

        test("H4: the same when only her year was shown since then: the year goes back, her name stays") {
            for (redone in listOf(false, true)) {
                val world = World()
                world.by(ANNA, MILK, Edit(ItemFields(MILK), ItemFields(OAT, 1979)))
                world.offline(Edit(ItemFields(MILK), ItemFields(SKIMMED, 1980)))
                if (redone) listOf(true, false).forEach { world.tap(undo = it) }
                world.annas -= world.by(ANNA, MILK, rename(SKIMMED, OAT))
                world.by(ANNA, MILK, HistoryChange.SetHave(true))
                world.tap()
                world.values(MILK).fields shouldBe ItemFields(OAT, 1979)
                world.all()
                world.values(MILK).fields shouldBe ItemFields(OAT)
            }
        }

        test("H4: only her year was shown, then I changed the later name without an entry: that name stays") {
            val world = World()
            world.by(ANNA, MILK, Edit(ItemFields(MILK), ItemFields(OAT, 1979)))
            world.offline(Edit(ItemFields(MILK), ItemFields(SKIMMED, 1980)))
            world.annas -= world.by(ANNA, MILK, rename(SKIMMED, "Soy milk"))
            world.by(ANNA, MILK, HistoryChange.SetHave(true)) // hides who wrote the item last
            world.tap()
            world.values(MILK).fields shouldBe ItemFields("Soy milk", 1979)
            world.by(ME, MILK, rename("Soy milk", "Rye milk"))
            world.all()
            world.values(MILK).fields shouldBe ItemFields("Soy milk")
        }

        test("H4: the same when her name was shown and I put mine on again before that") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            world.offline(rename(MILK, SKIMMED))
            listOf(true, false).forEach { world.tap(undo = it) }
            world.annas -= world.by(ANNA, MILK, rename(SKIMMED, OAT))
            world.by(ANNA, MILK, HistoryChange.SetHave(true)) // hides who wrote the item last
            world.all().last() shouldBe "${StepPlan.ChangedSince}"
            world.name() shouldBe OAT
        }

        test("H5: a name and a year, her name shown and mine put on again: undoing all takes the year too") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            world.offline(Edit(ItemFields(MILK), ItemFields(SKIMMED, 1980)))
            world.tap()
            world.tap(undo = false)
            world.all() shouldBe listOf(OAT, MILK)
            world.values(MILK).fields shouldBe ItemFields(MILK)
        }

        test("H4: her name and year are dropped, an early Redo writes only the year: the next Undo shows her year") {
            val world = World()
            world.by(ANNA, MILK, Edit(ItemFields(MILK), ItemFields(OAT, 1979)))
            val save = Edit(ItemFields(MILK), ItemFields(SKIMMED, 1980))
            world.offline(Edit(save.after, save.before), undoes = world.offline(save))
            world.dropped += world.stacks().undo.map { it.key }
            world.by(ANNA, MILK, rename(MILK, "Soy milk"))
            world.tap(undo = false)
            world.values(MILK).fields shouldBe ItemFields("Soy milk", 1980)
            world.tap()
            world.values(MILK).fields shouldBe ItemFields("Soy milk", 1979)
        }

        // World.tap checks that no step writes over the name without an entry.
        test("random: early Undos and Redos after her edit: undo all, redo all and undo all ends where undo all did") {
            var unlogged = 0
            checkAll(1000, Arb.long()) { seed ->
                val rnd = Random(seed)
                val world = World()
                world.by(ANNA, MILK, Edit(ItemFields(MILK), ItemFields("ABC".random(rnd).toString(), 1979)))
                val ids = mutableMapOf<String?, String>()
                for (next in offlinePhone(rnd).mine) {
                    ids[next.id] = world.offline(next.change, ids[next.undoes], ids[next.redoes])
                }
                withClue("${world.mine} ${world.annas}") {
                    if (rnd.nextBoolean() && MILK in world.items) {
                        world.annas -= world.by(ANNA, MILK, rename(world.name(), "Soy milk"))
                        world.by(ME, MILK, rename("Soy milk", "Rye milk"))
                        world.all()
                        world.name() shouldBe "Soy milk"
                        unlogged++
                    }
                    world.all()
                    val first = world.state()
                    world.all(undo = false)
                    world.all()
                    world.state() shouldBe first
                }
            }
            unlogged shouldBeGreaterThan 100
        }

        test("a tick of mine after the edit in conflict leaves its two steps there") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            world.offline(rename(MILK, SKIMMED))
            world.by(ME, MILK, HistoryChange.SetHave(true))
            world.stacks().undo.map { it.half } shouldBe listOf(ConflictHalf.Before, ConflictHalf.Other, null)
            world.by(ME, MILK, Remove(world.values(MILK), mine = false)) // nor does a removal change what they do
            world.stacks().undo[1].change shouldBe rename(OAT, SKIMMED)
            world.all() shouldBe listOf(SKIMMED, SKIMMED, OAT, MILK)
        }

        test("only the other members' entries of that item count, and a new change of mine ends the redo") {
            val world = World(MILK, "Bread")
            world.by(ANNA, MILK, rename(MILK, OAT))
            world.by(ANNA, "Bread", rename("Bread", "Rye"))
            world.offline(rename(MILK, SKIMMED))
            world.by(ME, "Bread", rename("Rye", "Rye bread"))
            world.all() shouldBe listOf(SKIMMED, OAT, MILK)
            val all = mapOf("bo" to emptyList(), ANNA to world.annas)
            History.stacks(world.mine.take(1), others = all).undo.map { it.by } shouldBe listOf(emptySet(), setOf(ANNA))
            world.by(ME, "Bread", rename("Rye", "Bun"))
            world.stacks().redo shouldBe emptyList()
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

        test("H4: what she wrote after my change stops both steps, and only of the fields she wrote") {
            val world = World()
            world.by(ANNA, MILK, Edit(ItemFields(MILK), ItemFields(OAT, 1979)))
            world.offline(Edit(ItemFields(MILK), ItemFields(SKIMMED, 1980, 2003)))
            world.by(ANNA, MILK, rename(SKIMMED, "Soy milk"))
            val fields = { world.values(MILK).fields }
            world.tap()
            fields() shouldBe ItemFields("Soy milk", 1979, 2003)
            world.tap()
            fields() shouldBe ItemFields("Soy milk")
            world.tap() shouldBe null
            world.all(undo = false)
            fields() shouldBe ItemFields("Soy milk", 1980, 2003)
        }

        // My log alone says that the other half is undone, when hers is gone (H9) or nobody has looked.
        test("H4: a dropped step leaves the other one of its conflict there, and Redo puts that one on again") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            world.offline(Edit(ItemFields(MILK), ItemFields(SKIMMED, 1980)))
            world.by(ANNA, MILK, rename(SKIMMED, "Soy milk"))
            world.tap() shouldBe StepPlan.ChangedSince
            world.tap()
            world.values(MILK).fields shouldBe ItemFields("Soy milk")
            History.stacks(world.mine).run { undo.size to redo.map { it.half } } shouldBe
                (0 to listOf(ConflictHalf.Before))
            world.annas.clear()
            world.tap() shouldBe null
            world.tap(undo = false)
            world.values(MILK).fields shouldBe ItemFields("Soy milk", 1980)
            world.stacks().undo.map { it.half } shouldBe listOf(ConflictHalf.Before)
        }

        test("H4: a dropped step is there again once my other phone's Undo and Redo wrote it") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            val mine = world.offline(rename(MILK, SKIMMED))
            world.dropped +=
                world
                    .stacks()
                    .undo
                    .last()
                    .key
            world.by(ME, MILK, rename(SKIMMED, OAT)) { it.copy(undoes = mine, half = ConflictHalf.Other) }
            world.by(ME, MILK, rename(OAT, SKIMMED)) { it.copy(redoes = mine, half = ConflictHalf.Other) }
            world.all() shouldBe listOf(OAT, MILK)
        }

        test("H4: she renamed it before my Redo landed: no Undo puts her earlier name over that one") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            val mine = world.offline(rename(MILK, SKIMMED))
            world.tap()
            val seen = world.clock
            world.by(ANNA, MILK, rename(OAT, "Soy milk"))
            world.by(ME, MILK, rename(OAT, SKIMMED), seen) { it.copy(redoes = mine, half = ConflictHalf.Other) }
            world.all() shouldNotContain OAT
        }

        test("H5: my other phone's unseen name is shown once, then its own step is undone; the same name counts once") {
            for ((name, shown) in listOf(OAT to listOf(OAT, MILK), SKIMMED to listOf(MILK))) {
                val world = World()
                world.offline(rename(MILK, name))
                world.offline(rename(MILK, SKIMMED))
                world.stacks().undo.forEach { it.by shouldBe emptySet() }
                world.all() shouldBe shown
                world.all(undo = false).last() shouldBe SKIMMED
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
            world.stacks().redo.map { it.half } shouldBe listOf(ConflictHalf.Other)
            world.all() shouldBe listOf(MILK)
        }

        // Her log goes with her, or this phone has not read it: mine keeps what I did about her version.
        test("H9: her log is gone after an Undo showed her version: the steps are the same from my log alone") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            world.offline(rename(MILK, SKIMMED))
            world.tap()
            val steps = { stacks: HistoryStacks ->
                listOf(stacks.undo, stacks.redo).map { steps -> steps.map { it.half to it.change } }
            }
            val before = steps(world.stacks())
            steps(History.stacks(world.mine)) shouldBe before
            world.annas.clear()
            steps(world.stacks()) shouldBe before
            world.all() shouldBe listOf(MILK)
        }

        test("nobody looked for a conflict: none is found, and each change is one step") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            val mine = world.offline(rename(MILK, SKIMMED))
            History.stacks(world.mine).undo shouldBe listOf(HistoryStep(mine, world.mine.last()))
        }

        // trace: M3-11.1.1 SYNC-04.1 SYNC-04.2 SYNC-04.4 SYNC-04.6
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

        test("H5: an Undo that was to show her name lands on a newer one: the next Undo shows that") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            val seen = world.clock
            world.by(ANNA, MILK, rename(OAT, "Soy milk"))
            val mine = world.offline(rename(MILK, SKIMMED))
            world.by(ME, MILK, rename(SKIMMED, OAT), seen) { it.copy(undoes = mine, half = ConflictHalf.Other) }
            val late = world.stacks()
            late.undo.map { it.half } shouldBe listOf(ConflictHalf.Before, ConflictHalf.Other)
            late.redo.map { it.half to it.change } shouldBe listOf(null to rename(SKIMMED, OAT))
            world.by(ME, MILK, rename(OAT, SKIMMED), seen) { it.copy(redoes = mine, half = ConflictHalf.Other) }
            world.stacks().redo shouldBe emptyList()
            world.all() shouldBe listOf("Soy milk", MILK)
            world.all(undo = false).last() shouldBe SKIMMED
        }

        test(
            "H5: her name and year were shown only in part: the next Undo shows the rest, Redo puts all of mine back",
        ) {
            for (removed in listOf(false, true)) {
                val world = World()
                world.by(ANNA, MILK, rename(MILK, OAT))
                val seen = world.clock
                world.by(ANNA, MILK, Edit(ItemFields(OAT), ItemFields(OAT, 1979)))
                val save = Edit(ItemFields(MILK), ItemFields(SKIMMED, 1980, 2003))
                val mine = world.offline(if (removed) REMOVAL else save)
                val undo = if (removed) Add(SEEN.copy(fields = ItemFields(OAT))) else rename(SKIMMED, OAT)
                repeat(if (removed) 1 else 2) {
                    // both my phones at once: it counts once (H2)
                    world.by(ME, MILK, undo, seen) { entry -> entry.copy(undoes = mine, half = ConflictHalf.Other) }
                }
                world.stacks().redo.size shouldBe 1
                world.tap()
                world.values(MILK).fields shouldBe ItemFields(OAT, 1979, if (removed) null else 2003)
                world.all()
                world.values(MILK).fields shouldBe if (removed) ItemFields(OAT, 1979) else ItemFields(MILK)
                world.all(undo = false)
                world.items[MILK]?.fields shouldBe save.after.takeIf { !removed }
                world.all()
                world.values(MILK).fields shouldBe if (removed) ItemFields(OAT, 1979) else ItemFields(MILK)
            }
        }

        test(
            "H4: offline I remove the item, undo and redo that, and she wrote it again: her first value is not shown",
        ) {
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
                    world.all() shouldBe listOf(MILK) // that her second one is shown first is for M3-11.1.3
                    world.values(MILK) shouldBe SEEN
                    world.all(undo = false)
                }
            }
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

        test(
            "H2: both my phones tap Redo at once after an early Undo and the one that showed her name: it counts once",
        ) {
            for ((change, undo) in listOf(REMOVAL to Add(SEEN), rename(MILK, SKIMMED) to rename(SKIMMED, MILK))) {
                val world = World()
                world.by(ANNA, MILK, rename(MILK, OAT))
                val mine = world.offline(change)
                world.offline(undo, undoes = mine)
                world.tap()
                val seen = world.clock
                repeat(2) {
                    world.by(
                        ME,
                        MILK,
                        rename(OAT, MILK),
                        seen,
                    ) { entry -> entry.copy(redoes = mine, half = ConflictHalf.Other) }
                }
                world.all(undo = false) shouldBe listOf(if (change == REMOVAL) "(removed)" else SKIMMED)
            }
        }

        // Only the year is shown: the name in a first Undo, or an older one than her last.
        test("H4: her name and year were shown in two Undos or in part: a later name without an entry stays") {
            for ((older, later) in listOf(false to SKIMMED, true to "Rice milk")) {
                val world = World()
                val first = ItemFields(OAT, 1979.takeIf { older })
                world.by(ANNA, MILK, Edit(ItemFields(MILK), first))
                val seen = world.clock
                world.by(ANNA, MILK, Edit(first, ItemFields(if (older) "Soy milk" else OAT, 1979)))
                val mine = world.offline(Edit(ItemFields(MILK), ItemFields(SKIMMED, 1980)))
                val undo = Edit(ItemFields(SKIMMED, 1980), first.copy(releaseYear = if (older) 1979 else 1980))
                world.by(ME, MILK, undo, seen) { it.copy(undoes = mine, half = ConflictHalf.Other) }
                if (!older) world.tap()
                world.annas -= world.by(ANNA, MILK, rename(OAT, later))
                world.by(ME, MILK, rename(later, "Rye milk"))
                world.all()
                world.name() shouldBe later
            }
        }

        // My phone is offline from the start: its edits, Undos and Redos land in between Anna's. World.tap checks that
        // no Undo writes what she wrote since. What a late Undo or Redo of mine replaced is for M3-11.1.3.
        test("random: undoing all shows her last name that an edit of mine replaced unseen; redoing all undoes that") {
            var (shown, redone) = 0 to 0
            checkAll(1000, Arb.long()) { seed ->
                val rnd = Random(seed)
                val name = { "ABC".random(rnd).toString() }
                val phone = offlinePhone(rnd)
                val world = World()
                val ids = mutableMapOf<String?, String>()
                var hers: String? = null // her name, while it is on the list
                var lost: String? = null // her name that an edit of mine replaced, till she writes one again
                for (next in phone.mine) {
                    val now = world.items[MILK]?.fields
                    val new = now?.copy(name = name())?.takeIf { it != now }
                    if (rnd.nextBoolean() && now != null && new != null) {
                        world.by(ANNA, MILK, Edit(now, new))
                        hers = new.name
                        lost = null
                    }
                    ids[next.id] = world.offline(next.change, ids[next.undoes], ids[next.redoes])
                    val change = next.change
                    if (ItemField.Name !in written(change)) continue
                    val seen =
                        if (change is Edit) {
                            listOf(
                                change.before.name,
                                change.after.name,
                            )
                        } else {
                            listOf((change as? Remove)?.item?.fields?.name)
                        }
                    if (next.undoes == null && next.redoes == null && hers !in seen) lost = hers ?: lost
                    hers = null
                }
                val (last, stacks) = world.state() to world.stacks()
                History.stacks(world.mine.shuffled(rnd), others = mapOf(ANNA to world.annas.shuffled(rnd))) shouldBe
                    stacks
                val later = world.annas.lastOrNull()?.copy(id = "z", at = Instant.ofEpochMilli(99))
                withClue("${world.mine} ${world.annas}") {
                    // What she writes after all of mine changes no step.
                    val more = mapOf(ANNA to world.annas + listOfNotNull(later))
                    History.stacks(world.mine, others = more) shouldBe stacks
                    val names = world.all()
                    if (lost != null && last[MILK]?.fields?.name != lost) {
                        names shouldContain lost
                        shown++
                    }
                    if (stacks.redo.isEmpty()) {
                        world.all(undo = false)
                        world.state() shouldBe last
                        if (stacks.undo.any { it.half == ConflictHalf.Other }) redone++
                    }
                }
            }
            listOf(shown, redone).forEach { it shouldBeGreaterThan 100 }
        }
    })
