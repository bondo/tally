package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.HistoryChange.Add
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Edit
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Remove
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
// trace: M3-11.1.1.2 SYNC-04.1 SYNC-04.2 SYNC-04.4 SYNC-04.5 SYNC-04.6

private const val ME = "me"
private const val ANNA = "anna"
private const val MILK = "Milk"
private val SEEN = World().values(MILK)

/** The item with a name and a year, and + when it is ticked, as "Oat", "Oat/1979" or "Oat+"; "-": it is not there. */
private fun item(text: String): ItemValues? {
    val (name, year) = text.removeSuffix("+").let { it.substringBefore('/') to it.substringAfter('/', "") }
    return SEEN.copy(fields = ItemFields(name, year.toIntOrNull()), have = text.endsWith("+")).takeIf { text != "-" }
}

private fun World.text(): String {
    val (fields, have) = items[MILK]?.values ?: return "-"
    return listOfNotNull(fields.name, fields.releaseYear).joinToString("/") + if (have) "+" else ""
}

/** An edit, a tick, a removal ("Oat>-") or its Undo ("->Oat"). */
private fun change(text: String): HistoryChange {
    val (from, to) = text.split(">").map(::item)
    return when {
        from == null -> Add(to!!)
        to == null -> Remove(from, mine = false)
        from.fields != to.fields -> Edit(from.fields, to.fields)
        else -> SetHave(to.have)
    }
}

/**
 * Adds entries, the first with id 2: who wrote it, from and to what, and for an Undo or Redo of mine the entry and half
 * that it names, as U4 or R4 Other. Who is Anna, or for a phone of mine the last entry that it had seen.
 */
private fun World.play(history: String): World {
    for (words in history.split("; ").map { it.split(" ") }) {
        val (undoes, redoes) = "UR".map { words.getOrElse(2) { "" }.substringAfter(it, "").ifEmpty { null } }
        val seen = words[0].toIntOrNull()
        by(if (seen == null) ANNA else ME, MILK, change(words[1]), seen ?: clock) {
            it.copy(undoes = undoes, redoes = redoes, half = words.getOrNull(3)?.let(ConflictHalf::valueOf))
        }
    }
    return this
}

/** After [history], Undo all shows [shown], the last one being the end, and Redo all ends on [mine]. */
private data class TapCase(
    val name: String,
    val history: String,
    val shown: String,
    val mine: String = "Mine/1980",
)

private const val OLDER = "Anna Milk>Oat; Anna Oat>Soy; 1 Milk>Mine/1980"
private const val PART = "Anna Milk>Oat; Anna Oat>Oat/1979; 1 Milk>Mine/1980; 2 Mine/1980>Oat/1980 U4 Other"
private const val TWICE =
    "$PART; 5 Oat/1980>Oat/1979 U4 Other; 6 Oat/1979>Oat/1980 R4 Other; 6 Oat/1979>Oat/1980 R4 Other"
private const val GONE = "Anna Milk>Oat; Anna Oat>Oat/1979; 1 Milk>-; 2 ->Oat U4 Other"
private const val GONE_TWICE = "$GONE; 5 Oat>Oat/1979 U4 Other; 6 Oat/1979>Oat R4 Other; 6 Oat/1979>Oat R4 Other"
private const val TICKED = "Anna Milk>Oat; Anna Oat>Oat+; 1 Milk>-"
private const val EARLY = "Anna Milk>Oat; 1 Milk>Mine/1980; 1 Mine/1980>Milk U3"

/** A tap by a phone of mine that knows all of mine, but only the first [known] entries of hers. */
private fun World.staleTap(
    redo: Boolean,
    known: Int,
) {
    val hers = annas.take(known)
    val step = History.stacks(mine, others = mapOf(ANNA to hers)).next(redo) ?: return
    val back =
        when (val change = step.change) {
            is Add -> Remove(change.item, mine = false)
            is Remove -> Add(change.item)
            is Edit -> Edit(change.after, change.before)
            is SetHave -> SetHave(!change.have)
        }
    by(ME, MILK, back) {
        val tap = it.copy(half = step.half, base = hers.lastOrNull()?.at)
        if (redo) tap.copy(redoes = step.id) else tap.copy(undoes = step.id)
    }
}

/** What an Undo of an edit or a removal has not shown yet, and an Undo or Redo tapped too early. */
class PartlyShownConflictsTest :
    FunSpec({
        listOf(
            TapCase("H5: an Undo wrote an older name", "$OLDER; 2 Mine>Oat U4 Other", "Soy/1980, Milk"),
            TapCase("H5: the same after an early one", "$OLDER; 1 Mine/1980>Milk U4; 2 Mine>Oat U4 Other", "Soy, Milk"),
            TapCase("H5: an Undo wrote only her name, on two phones", "$PART; 2 Mine>Oat U4 Other", "Oat/1979, Milk"),
            TapCase(
                "H5: both steps were undone, knowing only her name",
                "$PART; 2 Oat/1980>Milk U4 Before",
                "Milk/1979, Milk",
            ),
            TapCase(
                "H2: her name and year were shown in two Undos, and two phones redo at once",
                TWICE,
                "Oat/1979, Milk",
            ),
            TapCase(
                "H5: two edits of mine before I saw her two",
                "Anna Milk>Oat/1979; 1 Milk>A/1980; Anna A>Soy; 1 A>Mine",
                "Soy/1980, A/1980, A/1979, A",
            ),
            TapCase(
                "H4: an early Undo and Redo, her name was shown, and she renames it again",
                "$EARLY; 1 Milk>Mine/1980 R3; 5 Mine>Oat U3 Other; Anna Oat>Soy",
                "Soy",
                "Soy/1980",
            ),
            // That her second name is shown first is for M3-11.1.3.
            TapCase("H4: she writes again before an early Redo", "$EARLY; Anna Milk>Soy; 1 Milk>Mine/1980 R3", "Milk"),
            TapCase(
                "H5: a phone redoes my name after the other one has undone both steps",
                "Anna Milk>Soy; 1 Milk>Mine/1980; 3 Mine>Soy U3 Other; 4 Soy/1980>Milk U3 Before; 4 Soy>Mine R3 Other",
                "Soy, Milk",
            ),
            TapCase(
                "H5: a phone undoes and redoes my name after the other one has redone the year",
                "Anna Milk>Milk/1979; 1 Milk>Mine/1980; 3 Mine/1980>Mine/1979 U3 Other; " +
                    "4 Mine/1979>Mine/1980 R3 Other; 4 Mine/1979>Milk U3 Before; 4 Milk>Mine/1979 R3 Before",
                "Milk",
            ),
            // That Mine stays, though my other phone has undone it, is for M3-11.1.3.
            TapCase(
                "H5: an early Undo of my other phone's name lands on mine: Redo goes back over it",
                "Anna Milk>Oat; 2 Oat>Mine; 1 Milk>B; 3 Mine>Oat U3",
                "Mine",
                "Mine",
            ),
            TapCase(
                "H5: my other phone edits it too, then her year is shown",
                "Anna Milk>Milk/1985; 1 Milk>A/1980; 3 A>Mine; 3 A/1980>A/1985 U3 Other",
                "A/1985, Milk",
            ),
            TapCase(
                "H5: a Redo of the whole edit writes over what was shown: that is shown again",
                "Anna Milk>Soy; 2 Soy>A; 2 Soy>Mine; 2 Mine>Soy U4; 3 A>Soy U3; 3 Soy>A R3; 5 Soy>A U4 Other",
                "Soy",
                "Mine",
            ),
            TapCase(
                "H4: both steps were dropped, then Redo puts my year on again: the next Undo takes that off",
                "Anna Milk>Oat; 1 Milk>Mine/1980; 3 Mine>Oat U3 Other; 4 Oat/1980>Milk U3 Before; " +
                    "Anna Milk>Soy; 4 Oat>Mine R3 Other",
                "Mine, Mine",
            ),
            TapCase(
                "H1: I rename it after both steps were undone, then my other phone's Redo of one lands: Redo stays off",
                "Anna Milk>Oat; 1 Milk>Mine; 3 Mine>Oat U3 Other; 4 Oat>Milk U3 Before; 5 Milk>Rye; " +
                    "5 Milk>Oat R3 Before",
                "Milk, Milk",
                "Oat",
            ),
            TapCase(
                "H5: my other phone's name was shown, then my early Undo and Redo land: mine can be undone",
                "1 Milk>Rye; 1 Milk>Mine; 3 Mine>Rye U3 Other; 3 Mine>Milk U3; 3 Milk>Mine R3",
                "Rye, Milk",
                "Mine",
            ),
            TapCase(
                "H5: both steps were undone, knowing an older name, and one redone: her last name comes first",
                "$OLDER; 2 Mine>Oat U4 Other; 2 Oat/1980>Milk U4 Before; 2 Milk>Oat/1980 R4 Before",
                "Soy/1980, Milk",
            ),
            TapCase(
                "H2: the same Redo from my other phone lands after my next change: that one is undone first",
                "Anna Milk>Oat; 1 Milk>Mine; 3 Mine>Oat U3 Other; 4 Oat>Mine R3 Other; 5 Mine>Mine/1980; " +
                    "4 Oat>Mine R3 Other",
                "Mine, Oat, Milk",
            ),
            TapCase(
                "H5: my other phone redoes the lower step after I had redone all: Redo still brings mine",
                "Anna Milk>Oat; 1 Milk>Mine/1980; 3 Mine>Oat U3 Other; 4 Oat/1980>Milk U3 Before; " +
                    "5 Milk>Oat/1980 R3 Before; 6 Oat>Mine R3 Other; 5 Mine>Oat R3 Before",
                "Milk",
            ),
            TapCase(
                "H5: offline I undo and redo the other version: the next Undo shows it again",
                "Anna Milk>Oat; 1 Milk>Mine/1980; 3 Mine>Oat U3 Other; 3 Oat>Mine R3 Other",
                "Oat/1980, Milk",
            ),
            TapCase(
                "H5: her name was shown, then my other phone undoes and redoes the whole edit: it is shown again",
                "Anna Milk>Oat; 1 Milk>Mine/1980; 3 Mine>Oat U3 Other; 3 Mine/1980>Milk U3; 5 Milk>Mine/1980 R3",
                "Oat/1980, Milk",
            ),
            TapCase(
                "H5: my other phone undoes the year without having seen my Redo: my name can still be undone",
                "Anna Milk>Milk/1979; 1 Milk>Mine/1980; 1 Mine/1980>Milk U3; 4 Milk>Milk/1979 U3 Other; " +
                    "4 Milk>Mine/1980 R3; 5 Milk/1979>Milk U3 Before",
                "Milk",
            ),
            TapCase(
                "H4: she renames it away and back after an Undo showed her name: a Redo of my year leaves it hers",
                "$EARLY; 4 Milk>Oat U3 Other; Anna Oat>Soy; Anna Soy>Oat",
                "Oat",
                "Oat/1980",
            ),
            TapCase(
                "H4: she writes her name again before my Undo to it lands: it stays hers",
                "$EARLY; Anna Milk>Oat; 4 Milk>Oat U3 Other",
                "Oat",
                "Oat/1980",
            ),
            TapCase(
                "H5: offline both my phones change it and undo that: Redo all brings my newest each time",
                "Anna Milk>Oat/1979; 1 Milk>Rye; 1 Milk>Mine/1980; 1 Mine/1980>Milk U4; 1 Rye>Milk U3",
                "Rye/1979, Rye, Oat, Milk",
            ),
            TapCase(
                "H5: my other phone redoes the year before my Undo of the lower step lands: it can still be undone",
                "$OLDER; 2 Mine>Oat U4 Other; 5 Oat/1980>Milk U4 Before; 6 Milk>Soy U4 Other; " +
                    "6 Milk>Oat/1980 R4 Before; 7 Soy>Milk U4 Before",
                "Soy/1980, Milk",
            ),
            TapCase(
                "H5: an Undo of a removal wrote an older name",
                "Anna Milk>Oat; Anna Oat>Soy; 1 Milk>-; 2 ->Oat U4 Other",
                "Soy",
                "-",
            ),
            TapCase("H5: an Undo of a removal wrote only her name, not her year", GONE, "Oat/1979", "-"),
            TapCase("H5: an Undo of a removal wrote her name, not her tick", "$TICKED; 2 ->Oat U4 Other", "Oat+", "-"),
            TapCase(
                "H5: the same after an early Undo: her tick is still a step of its own",
                "$TICKED; 1 ->Milk U4; 2 Milk>Oat U4 Other",
                "Oat+",
                "-",
            ),
            TapCase(
                "H5: a late early Undo of the removal lands on her version: that is shown again",
                "Anna Milk>Rice/1985; 1 Milk>-; 1 ->Milk U3; 2 Milk>Rice/1985 U3 Other; 1 ->Milk U3",
                "Rice/1985",
                "-",
            ),
            TapCase(
                "H4: the same, but she changed her version before that one lands: Redo still removes the item",
                "Anna Milk>Milk/1979; Anna Milk/1979>Milk/1985; 1 Milk>-; 4 ->Milk/1985 U4 Other; " +
                    "Anna Milk/1985>Milk/1979; 1 ->Milk U4",
                "Milk",
                "-",
            ),
            TapCase(
                "H5: two phones showed her last name and an older year at once: the next Undo takes the year off",
                "Anna Milk>Oat/1985; Anna Oat/1985>Oat; 1 Milk>-; 1 ->Milk U4; 2 Milk>Oat/1985 U4 Other; " +
                    "5 Milk>Oat U4 Other",
                "Oat",
                "-",
            ),
            TapCase(
                "H2: two phones undo the removal, the second after I had renamed the item: Redo brings that name",
                "Anna Milk>Milk/1985; 1 Milk>-; 1 ->Milk U3; 1 Milk>Rye/1980; 3 ->Milk U3; 1 Rye/1980>Milk U5",
                "Milk/1985",
                "Rye/1980",
            ),
            TapCase(
                "H5: my other phone redoes the removal after her version was shown: that is shown again",
                "Anna Milk>Rye/1985; 1 Milk>-; 1 ->Milk U3; 3 ->Rye/1985 U3 Other; 1 Milk>- R3",
                "Rye/1985",
                "-",
            ),
            TapCase(
                "H5: an early Undo lands on her name, then one of her tick that did not know that: her name is shown",
                "$TICKED; 1 ->Milk U4; 5 Milk>Oat U4 Other; 1 ->Milk U4; 6 Oat>Oat+ U4 Other",
                "Oat+",
                "-",
            ),
            TapCase(
                "H5: my other phone's name from before the removal, undone after it, does not come back",
                "Anna Milk>Oat; 2 Oat>Rye; 1 Milk>-; 2 ->Oat U4 Other; 2 Rye>Oat U3; 2 Oat>Rye R3",
                "Oat",
                "-",
            ),
            TapCase(
                "H5: the same with a tick of my other phone",
                "Anna Milk>Oat; 2 Oat>Oat+; 1 Milk>-; 2 ->Oat U4 Other; 2 Oat+>Oat U3; 2 Oat>Oat+ R3",
                "Oat",
                "-",
            ),
            TapCase(
                "H5: my other phone ticked it before the removal, and both are undone: the tick is not shown again",
                "Anna Milk>Oat; 2 Oat>Oat+; 1 Milk>-; 4 ->Oat+ U4 Other",
                "Oat",
                "-",
            ),
            TapCase(
                "H5: my other phone's name that still stands is shown, also after I undid a later change of mine",
                "Anna Milk>Soy; 1 Milk>Rye/1985; 2 Soy>-; 2 ->Soy U4; 2 Soy>Mine/1985",
                "Soy, Rye/1985, Soy/1985, Milk",
                "Mine/1985",
            ),
            TapCase(
                "H5: my other phone undoes an older removal once more, after a newer one: her name is still shown",
                "1 Milk>-; 2 ->Milk U2; Anna Milk>Oat; 3 Milk>-; 2 ->Milk U2",
                "Oat",
                "Milk",
            ),
            TapCase(
                "H5: the same with a tick of hers too",
                "1 Milk>-; 2 ->Milk U2; Anna Milk>Oat; Anna Oat>Oat+; 3 Milk>-; 2 ->Milk U2",
                "Oat, Oat+",
                "Milk",
            ),
            TapCase(
                "H5: the same, then a late Undo of the newer removal: Redo removes the item again",
                "1 Milk>-; 2 ->Milk U2; Anna Milk>Oat; 3 Milk>-; 2 ->Milk U2; 3 ->Milk U5",
                "Oat",
                "-",
            ),
            TapCase(
                "H5: my other phone renames an item of mine before my removal: undoing my add too leaves it removed",
                "1 ->Milk; 2 Milk>Oat; 2 Milk>-",
                "Oat, Milk, -",
                "-",
            ),
            TapCase(
                "H5: offline I undo my removal and my add of an item that she renamed: it comes back with her name",
                "1 ->Milk; Anna Milk>Soy; 2 Milk>-; 2 ->Milk U4; 2 Milk>- U2",
                "Soy",
                "Milk",
            ),
            TapCase(
                "H5: the same with a tick of hers too: both come back in one step",
                "1 ->Milk; Anna Milk>Oat; Anna Oat>Oat+; 2 Milk>-; 2 ->Milk U5; 2 Milk>- U2",
                "Oat+",
                "Milk",
            ),
            TapCase(
                "H5: the same, and my other phone renamed it after her: that name is shown first, then hers",
                "1 ->Milk; Anna Milk>Oat; 3 Oat>Rye; 2 Milk>-; 2 ->Milk U5; 2 Milk>- U2",
                "Rye, Oat",
                "Milk",
            ),
            TapCase(
                "H5: my other phone's late Undo of the add takes away her name, shown without her year: both come back",
                "1 ->Milk; Anna Milk>Oat; Anna Oat>Oat/1979; 2 Milk>-; 3 ->Oat U5 Other; 2 Milk>- U2",
                "Oat/1979",
                "Milk",
            ),
            TapCase(
                "H5: the same after I had undone my other phone's name: only her tick comes back",
                "1 ->Milk; 2 Milk>Rye; Anna Rye>Rye+; 2 Milk>-; 2 ->Milk U5; 3 Rye>Milk U3; 3 Milk>- U2",
                "Milk+",
                "Rye",
            ),
            TapCase(
                "H5: her tick was shown and I took it off, then a late Undo of the add: it comes back with her name",
                "1 ->Milk; Anna Milk>Milk+; Anna Milk>Oat; 2 Milk>-; 3 ->Milk+ U5 Other; 6 Milk+>Milk; 2 Milk>- U2",
                "-, Oat+",
                "Milk",
            ),
            TapCase(
                "H5: offline I undo my removal, rename and add: her last name, which I had seen, comes back too",
                "1 ->Milk; 2 Milk>A; Anna A>Oat; Anna Oat>A/1979; 3 A>-; 3 ->A U6; 3 A>Milk U3; 3 Milk>- U2",
                "A/1979",
                "A",
            ),
        ).forEach { case ->
            test(case.name) {
                val world = World().play(case.history)
                val all = { undo: Boolean -> generateSequence { world.tap(undo) }.map { world.text() }.toList() }
                all(true).joinToString() shouldBe case.shown
                repeat(2) {
                    all(false)
                    world.text() shouldBe case.mine
                    all(true)
                    world.text() shouldBe case.shown.substringAfterLast(", ")
                }
                world.play("Anna ${world.text()}>Rice/1999")
                world.stacks().offered.undo shouldBe false // what she writes later brings no step back
            }
        }

        test("H4: both steps are dropped: a Redo that writes only the year leaves the one of her version dropped") {
            val world = World().play(EARLY)
            world.annas -= world.by(ANNA, MILK, Edit(ItemFields(MILK), ItemFields("Soy")))
            world.by(ANNA, MILK, SetHave(true)) // hides who wrote the item last
            world.all()
            world.tap(undo = false)
            world.text() shouldBe "Soy/1980+"
            world.all() shouldBe listOf("Soy")
            world.text() shouldBe "Soy+"
        }

        test("H4: the lower step is dropped: a Redo of the other version's year does not bring it back") {
            val world = World().play("1 Milk>Milk/1979; 2 Milk/1979>Milk U2; 2 Milk/1979>Oat/1985; Anna Oat>Rye")
            world.all()
            world.all(undo = false) shouldBe listOf("Rye")
            world.all() shouldBe listOf("Rye")
        }

        test("H4: the step with the rest of her version is dropped: Redo still puts mine back") {
            val world = World().play(PART)
            world.dropped += world.stacks().undo.map { it.key }
            world.stacks().offered shouldBe StepsOffered(undo = false, redo = true)
            world.all(undo = false) shouldBe listOf("Mine")
            World().play(TWICE).all(undo = false) shouldBe listOf("Mine") // two phones at once count once (H2)
            World().play(GONE_TWICE).all(undo = false) shouldBe listOf("(removed)")
        }

        // The second Undo all goes one step further here too (M3-11.1.3).
        test("H5: my other phone undoes its edit from before the removal: Redo all removes the item") {
            val world = World().play("1 Milk>Rye/1985; 1 Milk>-; 1 ->Milk U3; 1 Rye/1985>Milk U2")
            world.all()
            world.all(undo = false).last() shouldBe "(removed)"
        }

        test("H2: two phones undo the removal, she renames it in between: Redo says once that it was changed") {
            val world = World().play("Anna Milk>Soy; 1 Milk>-; 1 ->Milk U3; Anna Milk>Rye; 3 ->Soy U3 Other")
            world.all(undo = false) shouldBe listOf("${StepPlan.ChangedSince}")
        }

        test("H4: my other phone's name is undone after she had written the same herself: hers is still shown") {
            val hers = "Anna Milk>Oat; 2 Oat>Rye; Anna Rye>Soy; Anna Soy>Rye"
            World().play("$hers; 1 Milk>-; 1 ->Milk U6; 3 Rye>Oat U3").all() shouldBe listOf("Rye")
        }

        // That Rye comes back, though it was undone, is for M3-11.1.3.
        test("H5: I undo my first rename and the removal: my other phone's second rename is still shown") {
            val world = World().play("1 Milk>Rye; 2 Rye>Mine; 2 Rye>-; 2 ->Rye U4; 2 Rye>Milk U2")
            world.all() shouldBe listOf("Mine", "Rye")
            world.all(undo = false).last() shouldBe "(removed)"
            world.all().last() shouldBe "Rye"
        }

        test("H5: a Redo of the removal after one of her tick alone: her name is again shown first, then her tick") {
            val taps = "6 Oat>Oat+ U4 Other; 7 Oat+>Oat R4 Other; 7 Oat+>- R4 Other; 1 ->Milk U4"
            val world = World().play("$TICKED; 1 ->Milk U4; 5 Milk>Oat U4 Other; $taps")
            world.tap()
            world.text() shouldBe "Oat"
            world.tap()
            world.text() shouldBe "Oat+"
        }

        test("H5: the tick of her version was shown, not her name: an Undo after a Redo of that takes the Redo back") {
            val world = World().play("Anna Milk>Milk+; Anna Milk+>Soy+; 1 Milk>-; 1 ->Milk U4; 2 Milk>Milk+ U4 Other")
            world.tap(undo = false)
            world.tap()
            world.text() shouldBe "Milk+"
        }

        test("H4: the step for her name is dropped after an early Undo: a Redo of her tick does not bring it back") {
            val world = World().play("$TICKED; 1 ->Milk U4; Anna Milk>Soy")
            world.all() shouldBe listOf("${StepPlan.ChangedSince}", "Soy")
            world.tap(undo = false)
            world.text() shouldBe "Soy"
            world.all() shouldBe listOf("Soy")
            world.text() shouldBe "Soy+"
        }

        // The second Undo all goes one step further, on main too, so this is no row of the table.
        test("H5: offline I rename it again and undo both, over an unseen name of hers: Redo all brings my second") {
            val world = World().play("1 Milk>Rye; Anna Rye>Oat; 2 Rye>Mine; 2 Mine>Rye U4; 2 Rye>Milk U2")
            world.all() shouldBe listOf("Oat", "Rye")
            world.all(undo = false).last() shouldBe "Mine"
        }

        // She writes first, then nobody but me; each phone of mine knows all of mine and only the first of hers.
        test("random: taps by phones that knew only a part of hers: Undo all takes mine back, Redo all puts it on") {
            checkAll(1000, Arb.long()) { seed ->
                val (rnd, world) = Random(seed) to World()
                repeat(rnd.nextInt(1, 4)) {
                    val next = ItemFields(listOf("Oat", "Soy", MILK).random(rnd), listOf(null, 1979, 1985).random(rnd))
                    val now = world.values(MILK)
                    if (next != now.fields) world.by(ANNA, MILK, Edit(now.fields, next))
                    // That she takes her tick back is for M3-11.1.3.
                    if (!now.have && rnd.nextInt(3) == 0) world.by(ANNA, MILK, SetHave(true))
                }
                val hers = world.values(MILK)
                val mine = hers.copy(fields = ItemFields("Mine", 1980)).takeIf { rnd.nextBoolean() }
                world.offline(if (mine == null) Remove(SEEN, mine = false) else Edit(SEEN.fields, mine.fields))
                repeat(rnd.nextInt(5)) { world.staleTap(rnd.nextInt(3) == 0, rnd.nextInt(world.annas.size + 1)) }
                val end = if (mine == null) hers else hers.copy(fields = SEEN.fields)
                withClue("${world.mine} ${world.annas}") {
                    repeat(2) {
                        for ((undo, item) in listOf(true to end, false to mine)) {
                            world.all(undo) shouldNotContain "${StepPlan.ChangedSince}"
                            world.items[MILK]?.values shouldBe item
                        }
                    }
                }
            }
        }
    })
