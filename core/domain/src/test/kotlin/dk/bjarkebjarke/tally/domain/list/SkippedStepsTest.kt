package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.HistoryChange.SetHave
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

// trace: M3-28 ITEM-06.3
// trace: M3-25.3 ITEM-08.15

private val DONE = ItemStep.Done(SetHave(false), "Bread")

private fun step(
    id: String,
    half: ConflictHalf? = null,
) = HistoryStep(id, HistoryEntry(id, null, "Milk", SetHave(true)), half)

/** What one tap answers after the changes it passed over, and which it passes over. */
class SkippedStepsTest :
    FunSpec({
        // the names of the changes passed over, what the tap ended with, and its answer
        val single = ItemStep.ChangedSince("Milk")
        val cases =
            listOf(
                Triple(listOf<String>(), DONE, DONE),
                Triple(listOf(), single, single),
                Triple(listOf("Milk"), DONE, ItemStep.Skipped(1, DONE)),
                Triple(listOf("Milk"), ItemStep.ListFull, ItemStep.Skipped(1, ItemStep.ListFull)),
                Triple(listOf("Milk"), ItemStep.Nothing, single),
                Triple(listOf("Milk"), ItemStep.Failed, single),
                Triple(listOf("Milk", "Eggs"), ItemStep.Nothing, ItemStep.Skipped(2, ItemStep.Nothing)),
                // the last one was refused while the tap waited: it is one more with nothing taken back
                Triple(listOf("Eggs"), single, ItemStep.Skipped(2, ItemStep.Nothing)),
            )
        for ((names, end, answer) in cases) {
            test("after ${names.size} changes, $end answers $answer") {
                val skipped = SkippedSteps()
                names.forEachIndexed { n, name -> skipped.add(step("$n"), name) }
                skipped.answer(end) shouldBe answer
            }
        }

        test("a move whose item has another place says so when it is the only one passed over (M2.md K16)") {
            val moved = ItemStep.MovedSince("Milk")
            val nothing = ItemStep.Skipped(2, ItemStep.Nothing)
            // whether each change passed over is such a move, what the tap ended with, and its answer
            for ((moves, end, answer) in listOf(
                Triple(listOf(true), ItemStep.Nothing, moved),
                Triple(listOf(true), ItemStep.Failed, moved),
                Triple(listOf(true), DONE, ItemStep.Skipped(1, DONE)),
                Triple(listOf(true, true), ItemStep.Nothing, nothing),
                Triple(listOf(true, false), ItemStep.Nothing, nothing),
                Triple(listOf(true), single, nothing),
                Triple(listOf(false), moved, nothing),
            )) {
                val skipped = SkippedSteps()
                moves.forEachIndexed { n, move -> skipped.add(step("$n"), "Milk", move) }
                skipped.answer(end) shouldBe answer
            }
        }

        test("both steps of one change in conflict count once (M3.md H4)") {
            val skipped = SkippedSteps()
            skipped.add(step("1"), "Eggs")
            for (half in ConflictHalf.entries) skipped.add(step("2", half), "Milk")
            skipped.answer(DONE) shouldBe ItemStep.Skipped(2, DONE)
        }

        val history = OpenHistory("me")
        val noted = { item: String -> history.note(item, null, SetHave(true)).also(history::settled) }
        val refused = { id: String ->
            history.denied(id)
            history.waits.checking(id)
        }
        val sentAgain = { id: String ->
            history.resent(id)
            history.waits.checked(id)
        }
        val undo = { history.stacks().undo.last() }

        test("a tap passes over a change, also one refused and sent again before the tap") {
            for (before in listOf(false, true)) {
                val id = noted("Milk")
                if (before) refused(id)
                if (before) sentAgain(id)
                val tap = StepTap(history, redo = false)
                tap.skips(undo()) shouldBe true
                tap.skipped.answer(DONE) shouldBe ItemStep.Skipped(1, DONE)
            }
        }

        test("a tap does not pass over a change refused since the tap, or checked then, and sent again (M2-321)") {
            for (early in listOf(false, true)) {
                noted("Bread")
                val id = noted("Milk")
                if (!early) refused(id)
                val tap = StepTap(history, redo = false)
                if (early) refused(id)
                sentAgain(id)
                tap.skips(undo()) shouldBe false
                tap.skipped.answer(ItemStep.Nothing) shouldBe ItemStep.Nothing // not counted: the tap ends with it
                StepTap(history, redo = false).skips(undo()) shouldBe true
            }
        }

        test("a tap does not pass over a change that was refused since the tap, or whose Undo was") {
            val id = noted("Milk")
            val undone = history.note("Milk", null, SetHave(false), undoes = id).also(history::settled)
            for (one in listOf(id, undone)) {
                val tap = StepTap(history, redo = true)
                refused(one)
                sentAgain(one)
                tap.skips(history.stacks().redo.last()) shouldBe false
            }
        }

        test("a change passed over and refused after that does not end the tap") {
            val milk = OpenHistory("me")
            val (older, newer) = listOf("Bread", "Milk").map { milk.note(it, null, SetHave(true)).also(milk::settled) }
            val tap = StepTap(milk, redo = false)
            val gone = checkNotNull(tap.next)
            milk.plan(gone, null, null, 1) shouldBe StepPlan.ChangedSince
            tap.skips(gone) shouldBe true
            milk.denied(newer)
            (tap.lost to tap.next?.id) shouldBe (null to older)
        }

        test("a tap that passed over a change leaves one that I make after that") {
            val milk = OpenHistory("me")
            val change = { have: Boolean -> milk.note("Milk", null, SetHave(have)).also(milk::settled) }
            change(true)
            val newer = change(false)
            val tap = StepTap(milk, redo = false)
            milk.plan(checkNotNull(tap.next).also { it.id shouldBe newer }, null, null, 1)
            tap.skips(HistoryStep(newer, milk.entries.last()))
            change(true)
            tap.next shouldBe null
        }
    })
