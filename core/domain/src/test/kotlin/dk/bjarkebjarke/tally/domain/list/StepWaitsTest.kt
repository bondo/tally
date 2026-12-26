package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.HistoryChange.Add
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Remove
import dk.bjarkebjarke.tally.domain.list.HistoryChange.SetHave
import io.kotest.core.spec.IsolationMode
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.time.Instant
import kotlin.random.Random

// trace: M2-321 ITEM-06.3

private const val ME = "me"

/** What a tap on Undo waits for, on a history with my tick of Bread and then my removal of Milk, both settled. */
class StepWaitsTest :
    FunSpec({
        val (bread, milk) =
            listOf("Bread", "Milk").map {
                ListItem(it, it, false, null, null, ME, Instant.EPOCH, Instant.EPOCH, ME)
            }
        val history = OpenHistory(ME)
        val change = { item: ListItem, change: HistoryChange, undoes: String?, redoes: String? ->
            history.note(item.id, item, change, undoes, redoes).also(history::settled)
        }
        val tick = change(bread, SetHave(true), null, null)
        val removal = change(milk, Remove(milk.kept(Instant.EPOCH), mine = true), null, null)
        val back = { change(milk, Add(milk.kept(Instant.EPOCH)), removal, null) }
        val refused = { id: String ->
            history.denied(id)
            history.waits.checking(id)
        }
        val checked = { id: String, again: Boolean ->
            if (again) history.resent(id)
            history.waits.checked(id)
        }

        // Finding 4 of the code review on #1207, and R1-05 of #1620: the tap took the tick of Bread back.
        for ((early, again) in listOf(true to true, true to false, false to true, false to false)) {
            test("a tap is not of the step before a refused change, tapped early: $early, sent again: $again") {
                if (!early) refused(removal)
                val tap = StepTap(history, redo = false)
                if (early) refused(removal)
                (tap.known to tap.lost) shouldBe (false to null)
                history.stacks().undo.map { it.id } shouldBe listOf(tick)
                repeat(2) { checked(removal, again) } // the second time: nothing left to end
                tap.known shouldBe true
                if (again) tap.next?.id shouldBe removal
                tap.lost shouldBe if (again) null else "Milk"
                StepTap(history, redo = false).lost shouldBe null
            }
        }

        // R1-01 and S1-01 of #1620
        test("a Redo is not of the step before a refused Undo, and an Undo not of the one before a refused Redo") {
            back()
            val untick = change(bread, SetHave(false), tick, null)
            refused(untick)
            val redo = StepTap(history, redo = true)
            checked(untick, false)
            redo.next?.id shouldBe removal
            redo.lost shouldBe "Bread"
            val again = change(milk, Remove(milk.kept(Instant.EPOCH), mine = true), null, removal)
            refused(again)
            val undo = StepTap(history, redo = false)
            checked(again, false)
            undo.next?.id shouldBe tick
            undo.lost shouldBe "Milk"
        }

        // S2-01 of #1620
        test("a tap is of a change that was refused for good though my Undo of it, and my Redo, landed") {
            refused(removal)
            back()
            val redo = StepTap(history, redo = true)
            change(milk, Remove(milk.kept(Instant.EPOCH), mine = true), null, removal)
            val undo = StepTap(history, redo = false)
            checked(removal, false)
            listOf(redo, undo).map { it.known to it.lost } shouldBe List(2) { true to "Milk" }
        }

        // R2-01 of #1620
        test("an Undo that waits leaves a Redo tapped after it, and a Redo what the snackbar's Undo brought back") {
            val redo = StepTap(history, redo = true)
            back()
            val undo = StepTap(history, redo = false)
            change(milk, Remove(milk.kept(Instant.EPOCH), mine = true), null, removal)
            listOf(redo.next, undo.next) shouldBe listOf(null, null)
        }

        // R1-02 and S1-02 of #1620
        test("a change made after the tap is not taken back, but the step that an Undo since gave to a Redo is") {
            val tap = StepTap(history, redo = false)
            val redo = StepTap(history, redo = true)
            back()
            tap.next?.id shouldBe tick // the tap after another one
            redo.next?.id shouldBe removal
            change(bread, SetHave(false), null, null)
            tap.next shouldBe null
        }

        // R1-03 and S1-03 of #1620
        test("a refused change that I took back already does not hold up the step before it") {
            back()
            refused(removal)
            val tap = StepTap(history, redo = false)
            tap.known shouldBe true
            checked(removal, false)
            listOf(tap.lost, tap.next?.id) shouldBe listOf(null, tick)
        }

        // R1-04 of #1620
        test("a change newer than the refused one is taken back without a wait, and the next tap waits") {
            refused(removal)
            val newer = change(bread, SetHave(false), null, null)
            StepTap(history, redo = false).let { it.known to it.next?.id } shouldBe (true to newer)
            change(bread, SetHave(true), newer, null)
            StepTap(history, redo = false).known shouldBe false
        }

        test("a tap goes to the step that a refused Undo gave back") {
            val before = history.stacks().undo.last()
            val undo = back()
            refused(undo)
            val tap = StepTap(history, redo = false)
            tap.known shouldBe false
            checked(undo, false)
            tap.next shouldBe before
            tap.lost shouldBe null
        }

        test("a tap that waits goes on when the list is closed or the user signs out, as no answer may come") {
            for (ended in listOf<OpenHistories.() -> Unit>({ end("l1") }, { clear() })) {
                val all = OpenHistories()
                val (history, other) = listOf("l1", "l2").map { all.begin(ME, it) }
                val (id, _) = listOf(history, other).map { it.note("Milk", milk, SetHave(true)) }
                history.waits.checking(id)
                all.ended()
                history.run { quiet.value to waits.checks.value } shouldBe (true to emptySet())
                other.quiet.value shouldBe (all.of(ME, "l2") == null) // open still: it waits
                history.settled(id) // late
                history.waits.checking(id)
                history.run { quiet.value to waits.checks.value } shouldBe (true to emptySet())
            }
        }

        test("two taps at once: the second is of the step below the first one's, also when that is refused for good") {
            val newer = change(bread, SetHave(false), null, null)
            refused(removal)
            val taps = List(2) { StepTap(history, redo = false) }
            taps.first().next?.id shouldBe newer
            change(bread, SetHave(true), newer, null)
            taps.last().known shouldBe false
            checked(removal, false)
            taps.last().lost shouldBe "Milk"
        }

        test("of two refused changes the newest tells what a tap is of, also while the other is checked") {
            refused(tick)
            refused(removal)
            val tap = StepTap(history, redo = false)
            checked(removal, false)
            (tap.known to tap.lost) shouldBe (true to "Milk")
            val next = StepTap(history, redo = false)
            next.known shouldBe false
            checked(tick, true)
            next.next?.id shouldBe tick
        }

        test("random changes, answers and taps: no tap takes a step older than one it saw that was refused since") {
            var (taken, lost) = 0 to 0
            checkAll(500, Arb.long()) { seed ->
                val rnd = Random(seed)
                val random = OpenHistory(ME)
                val (unsettled, checking) = List(2) { mutableSetOf<String>() }
                val taps = mutableListOf<Pair<StepTap, List<HistoryStep>>>()
                repeat(40) { _ ->
                    val any = random.entries.randomOrNull(rnd)?.id
                    val op = if (any == null) 0 else rnd.nextInt(8)
                    val redo = rnd.nextInt(3) == 0
                    val (tap, saw) = taps.randomOrNull(rnd) ?: (null to emptyList())
                    val step = tap?.takeIf { it.known && it.lost == null }?.next
                    if (op == 0) unsettled += random.note("${rnd.nextInt(3)}", null, SetHave(true))
                    if (op == 1 && unsettled.remove(any)) random.settled(any!!)
                    if (op == 2 && any !in checking) random.denied(any!!)
                    if (op == 3 && any in random.denied) random.waits.checking(any!!.also(checking::add))
                    if (op == 4 && any in checking) random.resent(any!!)
                    if (op == 5) random.waits.checked(any!!.also(checking::remove))
                    if (op == 6) {
                        val whole = random.stacks(random.denied - checking)
                        taps += StepTap(random, redo) to if (redo) whole.redo else whole.undo
                    }
                    if (op == 7 && step != null) {
                        val refused = random.denied - checking
                        saw
                            .filter {
                                it.last.id > step.last.id
                            }.none { it.id in refused || it.last.id in refused } shouldBe
                            true
                        val undo = step.id.takeIf { !tap.redo }
                        unsettled += random.note("0", null, SetHave(false), undo, step.id.takeIf { tap.redo })
                        taken++
                    }
                    if (tap?.lost != null) lost++
                    random.quiet.value shouldBe unsettled.isEmpty()
                    random.waits.checks.value shouldBe checking
                }
            }
            (taken > 200 && lost > 500) shouldBe true
        }
    }) {
    override fun isolationMode() = IsolationMode.InstancePerTest
}
