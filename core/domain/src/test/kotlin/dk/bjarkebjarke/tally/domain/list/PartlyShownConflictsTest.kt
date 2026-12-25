package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.HistoryChange.Add
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Edit
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Remove
import dk.bjarkebjarke.tally.domain.list.HistoryChange.SetHave
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.ints.shouldBeGreaterThan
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

private val SEEN = World().values(MILK)
private val REMOVAL = Remove(SEEN, mine = false)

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

/** A tap on a phone of mine that knows all that I wrote, but only the first [known] entries of hers. */
private fun World.staleTap(
    undo: Boolean,
    known: Int,
) {
    val step = History.stacks(mine, others = mapOf(ANNA to annas.take(known))).next(redo = !undo) ?: return
    val back =
        when (val change = step.change) {
            is Add -> Remove(change.item, mine = false)
            is Remove -> Add(change.item)
            is Edit -> Edit(change.after, change.before)
            is SetHave -> SetHave(!change.have)
        }
    val seen = if (known == 0) START else annas[known - 1].at!!.toEpochMilli().toInt()
    by(ME, MILK, back, seen) {
        it.copy(undoes = step.id.takeIf { undo }, redoes = step.id.takeIf { !undo }, half = step.half)
    }
}

/** What an Undo of an edit or a removal has not shown yet; whole removals are in [RemovalConflictsTest]. */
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

        test("H5: the same for a removal: the next Undo shows her last name, and Redo removes the item") {
            for (early in listOf(false, true)) {
                val world = World()
                val seen = world.annaTwice(ItemFields(SOY))
                val mine = world.offline(REMOVAL)
                if (early) world.offline(Add(SEEN), undoes = mine)
                world.show(mine, if (early) rename(MILK, OAT) else Add(SEEN.copy(fields = ItemFields(OAT))), seen)
                repeat(2) {
                    world.all() shouldBe listOf(SOY)
                    world.all(undo = false).last() shouldBe "(removed)"
                }
            }
        }

        test("H5: her name was shown, not her year: the next Undo shows that, and Redo puts all of mine back") {
            for (removed in listOf(false, true)) {
                val world = World()
                val seen = world.annaTwice(ItemFields(OAT, 1979))
                val save = Edit(ItemFields(MILK), ItemFields(SKIMMED, 1980, 2003))
                val mine = world.offline(if (removed) REMOVAL else save)
                val undo = if (removed) Add(SEEN.copy(fields = ItemFields(OAT))) else rename(SKIMMED, OAT)
                repeat(if (removed) 1 else 2) { world.show(mine, undo, seen) } // both my phones: it counts once (H2)
                world.stacks().redo.size shouldBe 1
                world.tap()
                world.values(MILK).fields shouldBe ItemFields(OAT, 1979, if (removed) null else 2003)
                repeat(2) {
                    world.all()
                    world.values(MILK).fields shouldBe if (removed) ItemFields(OAT, 1979) else ItemFields(MILK)
                    world.all(undo = false)
                    world.items[MILK]?.fields shouldBe save.after.takeIf { !removed }
                }
            }
        }

        test("H5: offline I undid both steps and knew only her name: her year is shown, then goes back too") {
            val world = World()
            val seen = world.annaTwice(ItemFields(OAT, 1979))
            val mine = world.offline(SAVE)
            world.show(mine, rename(SKIMMED, OAT), seen)
            world.show(mine, Edit(ItemFields(OAT, 1980), ItemFields(MILK)), seen, ConflictHalf.Before)
            repeat(2) {
                world.tap()
                world.values(MILK).fields.releaseYear shouldBe 1979
                world.all()
                world.values(MILK).fields shouldBe ItemFields(MILK)
                world.all(undo = false).last() shouldBe SKIMMED
                world.values(MILK).fields shouldBe SAVE.after
            }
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
        }

        test("H4: all is undone, then she renames it once more: Undo stays off") {
            val world = World()
            world.by(ANNA, MILK, Edit(ItemFields(MILK), ItemFields(OAT, 1979)))
            world.offline(SAVE)
            world.by(ANNA, MILK, rename(SKIMMED, SOY))
            world.all()
            world.by(ANNA, MILK, rename(SOY, "Rice milk"))
            world.stacks().offered.undo shouldBe false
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
                world.values(MILK).fields shouldBe ItemFields(MILK)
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

        test("H2: her name and year were shown in two Undos, both my phones tap Redo at once: it counts once") {
            for (removed in listOf(false, true)) {
                val world = World()
                val seen = world.annaTwice(ItemFields(OAT, 1979))
                val mine = world.offline(if (removed) REMOVAL else SAVE)
                val oat = Add(SEEN.copy(fields = ItemFields(OAT)))
                world.show(mine, if (removed) oat else rename(SKIMMED, OAT), seen)
                world.tap()
                val back = Edit(ItemFields(OAT, 1979), ItemFields(OAT, if (removed) null else 1980))
                val now = world.clock
                repeat(2) {
                    world.by(ME, MILK, back, now) { e -> e.copy(redoes = mine, half = ConflictHalf.Other) }
                }
                world.all(undo = false) shouldBe listOf(if (removed) "(removed)" else SKIMMED)
            }
        }

        // Only the year is shown: the name in a first Undo, or an older one than her last.
        test("H4: her name and year were shown in two Undos or in part: a later name without an entry stays") {
            for ((older, later) in listOf(false to SKIMMED, true to "Rice milk")) {
                val world = World()
                val first = ItemFields(OAT, 1979.takeIf { older })
                world.by(ANNA, MILK, Edit(ItemFields(MILK), first))
                val seen = world.clock
                world.by(ANNA, MILK, Edit(first, ItemFields(if (older) SOY else OAT, 1979)))
                val undo = Edit(SAVE.after, first.copy(releaseYear = if (older) 1979 else 1980))
                world.show(world.offline(SAVE), undo, seen)
                if (!older) world.tap()
                world.annas -= world.by(ANNA, MILK, rename(OAT, later))
                world.by(ME, MILK, rename(later, "Rye milk"))
                world.all()
                world.name() shouldBe later
            }
        }

        // She writes first, then nobody but me: no later tap may say "changed since".
        test("random: taps by phones that knew only a part of hers: Undo all shows it and takes mine back, Redo mine") {
            var partly = 0
            checkAll(1000, Arb.long()) { seed ->
                val rnd = Random(seed)
                val world = World()
                repeat(rnd.nextInt(1, 4)) {
                    val now = world.values(MILK).fields
                    val next = ItemFields(listOf(OAT, SOY, MILK).random(rnd), listOf(null, 1979, 1985).random(rnd))
                    if (next != now) world.by(ANNA, MILK, Edit(now, next))
                    // That she takes her tick back is for M3-11.1.3.
                    if (!world.values(MILK).have && rnd.nextInt(3) == 0) world.by(ANNA, MILK, SetHave(true))
                }
                val hers = world.values(MILK)
                val removed = rnd.nextBoolean()
                world.offline(if (removed) REMOVAL else SAVE)
                repeat(rnd.nextInt(5)) {
                    world.staleTap(
                        undo = rnd.nextInt(3) > 0,
                        known =
                            rnd.nextInt(world.annas.size + 1),
                    )
                }
                if (world.mine.any { it.half == ConflictHalf.Other }) partly++
                withClue("${world.mine} ${world.annas}") {
                    repeat(2) {
                        world.all() shouldNotContain "${StepPlan.ChangedSince}"
                        val before = hers.copy(fields = ItemFields(MILK))
                        world.items[MILK]?.values shouldBe if (removed) hers else before
                        world.all(undo = false) shouldNotContain "${StepPlan.ChangedSince}"
                        world.items[MILK]?.values shouldBe hers.copy(fields = SAVE.after).takeIf { !removed }
                    }
                }
            }
            partly shouldBeGreaterThan 100
        }
    })
