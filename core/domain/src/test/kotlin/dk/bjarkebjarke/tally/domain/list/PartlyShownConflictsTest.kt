package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.HistoryChange.Edit
import dk.bjarkebjarke.tally.domain.list.HistoryChange.SetHave
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlin.random.Random

// trace: M3-11.1.1.1 SYNC-04.1 SYNC-04.2 SYNC-04.3 SYNC-04.5 SYNC-04.6

private const val ME = "me"
private const val ANNA = "anna"
private const val MILK = "Milk"
private const val OAT = "Oat milk"
private const val SOY = "Soy milk"
private const val SKIMMED = "Skimmed"

private fun rename(
    from: String,
    to: String,
) = Edit(ItemFields(from), ItemFields(to))

/** My edit of the name and a year, and its Undo by a phone that knew nothing of hers. */
private val SAVE = Edit(ItemFields(MILK), ItemFields(SKIMMED, 1980))
private val UNSAVE = Edit(SAVE.after, SAVE.before)

/** An Undo of [id] that was to show her version, by a phone of mine that had seen the list up to [seen]. */
private fun World.show(
    id: String,
    change: HistoryChange,
    seen: Int,
    half: ConflictHalf = ConflictHalf.Other,
) = by(ME, MILK, change, seen) { it.copy(undoes = id, half = half) }

/** Anna renames the item, and writes [then] after the time that is returned: all that a phone of mine has seen. */
private fun World.annaTwice(then: ItemFields): Int {
    by(ANNA, MILK, rename(MILK, OAT))
    return clock.also { by(ANNA, MILK, Edit(ItemFields(OAT), then)) }
}

/** What an Undo of an edit has not shown yet, and an Undo or Redo tapped too early. */
class PartlyShownConflictsTest :
    FunSpec({
        test("H5: an Undo wrote an older name of hers: the next two show her last and take my year back, Redo mine") {
            for (early in listOf(false, true)) {
                val world = World()
                val seen = world.annaTwice(ItemFields(SOY))
                val mine = world.offline(SAVE)
                if (early) world.offline(UNSAVE, undoes = mine)
                world.show(mine, rename(if (early) MILK else SKIMMED, OAT), seen)
                repeat(2) {
                    world.all() shouldBe listOf(SOY, MILK)
                    world.values(MILK).fields shouldBe ItemFields(MILK)
                    world.all(undo = false).last() shouldBe SKIMMED
                    world.values(MILK).fields shouldBe SAVE.after
                }
            }
        }

        test("H5, H2: her name was shown, not her year: the next Undo shows that; the same Redo twice counts once") {
            val world = World()
            val seen = world.annaTwice(ItemFields(OAT, 1979))
            val mine = world.offline(SAVE)
            repeat(2) { world.show(mine, rename(SKIMMED, OAT), seen) } // both my phones at once
            world.stacks().redo.size shouldBe 1
            world.tap()
            world.values(MILK).fields shouldBe ItemFields(OAT, 1979)
            val (back, now) = Edit(ItemFields(OAT, 1979), ItemFields(OAT, 1980)) to world.clock
            repeat(2) { world.by(ME, MILK, back, now) { e -> e.copy(redoes = mine, half = ConflictHalf.Other) } }
            world.all(undo = false) shouldBe listOf(SKIMMED)
        }

        test("H5: offline I undid both steps and knew only her name: her year is shown, then goes back too") {
            val world = World()
            val seen = world.annaTwice(ItemFields(OAT, 1979))
            val mine = world.offline(SAVE)
            world.show(mine, rename(SKIMMED, OAT), seen)
            world.show(mine, Edit(ItemFields(OAT, 1980), ItemFields(MILK)), seen, ConflictHalf.Before)
            world.tap()
            world.values(MILK).fields shouldBe ItemFields(MILK, 1979)
            world.all()
            world.values(MILK).fields shouldBe ItemFields(MILK)
        }

        test("H5: two edits of mine before I saw her two: the second Undo all is like the first") {
            val world = World()
            world.by(ANNA, MILK, Edit(ItemFields(MILK), ItemFields(OAT, 1979)))
            world.offline(SAVE)
            world.by(ANNA, MILK, rename(OAT, SOY), START)
            world.offline(rename(SKIMMED, "Rye milk"))
            repeat(2) {
                world.all() shouldBe listOf(SOY, SKIMMED, SKIMMED, SKIMMED)
                world.values(MILK).fields shouldBe ItemFields(SKIMMED)
                world.all(undo = false)
            }
            world.all()
            world.by(ANNA, MILK, rename(SKIMMED, "Rice milk"))
            world.stacks().offered.undo shouldBe false // what she writes later brings no step back
        }

        test("H4: an early Undo and Redo, her name was shown, she renames it again: my year still goes back") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            val mine = world.offline(SAVE)
            world.offline(UNSAVE, undoes = mine)
            world.offline(SAVE, redoes = mine)
            world.tap()
            world.by(ANNA, MILK, rename(OAT, SOY))
            world.all()
            world.values(MILK).fields shouldBe ItemFields(SOY)
        }

        // That her second name is shown first is for M3-11.1.3.
        test("H4: she wrote it again before my early Redo: her first name is not shown, and mine goes back") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            val mine = world.offline(SAVE)
            world.offline(UNSAVE, undoes = mine)
            world.by(ANNA, MILK, rename(MILK, SOY))
            val redo = world.by(ME, MILK, SAVE, START) { it.copy(redoes = mine) }
            world.stacks().undo.map { it.since } shouldBe listOf(redo.at)
            repeat(2) {
                world.all() shouldBe listOf(MILK)
                world.all(undo = false) shouldBe listOf(SKIMMED)
            }
        }

        test("H4: both steps are dropped: a Redo that writes only the year leaves the one of her version dropped") {
            val world = World()
            world.by(ANNA, MILK, rename(MILK, OAT))
            world.offline(UNSAVE, undoes = world.offline(SAVE))
            world.annas -= world.by(ANNA, MILK, rename(MILK, SOY))
            world.by(ANNA, MILK, SetHave(true)) // hides who wrote the item last
            world.all()
            world.tap(undo = false)
            world.values(MILK).fields shouldBe ItemFields(SOY, 1980)
            world.all() shouldBe listOf(SOY)
            world.values(MILK).fields shouldBe ItemFields(SOY)
        }

        test("H4: the step with the rest of her version is dropped: Redo still puts mine back") {
            val world = World()
            val seen = world.annaTwice(ItemFields(OAT, 1979))
            world.show(world.offline(SAVE), rename(SKIMMED, OAT), seen)
            world.dropped += world.stacks().undo.map { it.key }
            world.stacks().offered shouldBe StepsOffered(undo = false, redo = true)
            world.all(undo = false) shouldBe listOf(SKIMMED)
        }

        // She writes first, then nobody but me; each phone of mine knows all of mine and only the first of hers.
        test("random: taps by phones that knew only a part of hers: Undo all takes mine back, Redo all puts it on") {
            checkAll(1000, Arb.long()) { seed ->
                val (rnd, world) = Random(seed) to World()
                repeat(rnd.nextInt(1, 4)) {
                    val next = ItemFields(listOf(OAT, SOY, MILK).random(rnd), listOf(null, 1979, 1985).random(rnd))
                    val now = world.values(MILK).fields
                    if (next != now) world.by(ANNA, MILK, Edit(now, next))
                }
                world.offline(SAVE)
                repeat(rnd.nextInt(5)) {
                    val known = world.annas.take(rnd.nextInt(world.annas.size + 1))
                    val redo = rnd.nextInt(3) == 0
                    val step = History.stacks(world.mine, others = mapOf(ANNA to known)).next(redo)
                    (step?.change as? Edit)?.let { change ->
                        world.by(ME, MILK, Edit(change.after, change.before)) {
                            val tap = it.copy(half = step.half, base = known.lastOrNull()?.at)
                            if (redo) tap.copy(redoes = step.id) else tap.copy(undoes = step.id)
                        }
                    }
                }
                withClue("${world.mine} ${world.annas}") {
                    repeat(2) {
                        for ((undo, fields) in listOf(true to ItemFields(MILK), false to SAVE.after)) {
                            world.all(undo) shouldNotContain "${StepPlan.ChangedSince}"
                            world.values(MILK).fields shouldBe fields
                        }
                    }
                }
            }
        }
    })
