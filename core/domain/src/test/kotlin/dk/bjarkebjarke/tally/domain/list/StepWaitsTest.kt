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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import java.time.Instant
import kotlin.random.Random

// trace: M2-321 ITEM-06.3

private const val ME = "me"

/** What a tap on Undo waits for, on a history with my tick of Bread and then my removal of Milk, both settled. */
@OptIn(ExperimentalCoroutinesApi::class)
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
        val next = { history.stacks().next(redo = false)?.id }

        val step = { history.stacks().undo.last() }
        val back = { change(milk, Add(milk.kept(Instant.EPOCH)), removal, null) }
        val refused = { id: String ->
            history.denied(id)
            history.waits.checking(id)
        }
        val checked = { id: String, again: Boolean ->
            if (again) history.resent(id)
            history.waits.checked(id)
        }

        // Finding 4 of the code review on #1207: the tap took the tick of Bread back.
        test("a tap waits while a refused removal is checked, and then goes to that removal, sent again") {
            runTest {
                refused(removal)
                val tap = StepTap(history, redo = false)
                var tapped: String? = null
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    history.waits.checks.first { tap.known }
                    tapped = tap.next?.id
                }
                next() shouldBe tick
                history.resent(removal)
                tapped shouldBe null // what follows the denial is not done yet
                history.waits.checked(removal)
                tapped shouldBe removal
                tap.lost shouldBe null
            }
        }

        for (early in listOf(true, false)) {
            test("a tap is not of the step before a refused change that is not sent again, tapped early: $early") {
                if (!early) refused(removal)
                val tap = StepTap(history, redo = false)
                if (early) refused(removal)
                tap.known shouldBe false
                tap.lost shouldBe null
                repeat(2) { checked(removal, false) } // the second time: nothing left to end
                tap.known shouldBe true
                tap.lost shouldBe "Milk"
                StepTap(history, redo = false).let { listOf(it.lost, it.next?.id) } shouldBe listOf(null, tick)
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
            val before = step()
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
                val open = listOf("l1", "l2").map { all.begin(ME, it) }
                val ids = open.map { it.note("Milk", milk, SetHave(true)) }
                open.first().waits.checking(ids.first())
                all.ended()
                open.map { it.quiet.value } shouldBe listOf(true, all.of(ME, "l2") == null) // open still: it waits
                open
                    .first()
                    .waits.checks.value shouldBe emptySet()
                open.first().settled(ids.first()) // late, with the check still to come
                open.first().quiet.value shouldBe true
                open.first().waits.checking(ids.first())
                open
                    .first()
                    .waits.checks.value shouldBe emptySet()
            }
        }

        test("random orders of answers: quiet when every write is settled, and each check lasts till it is done") {
            checkAll(300, Arb.long()) { seed ->
                val rnd = Random(seed)
                val random = OpenHistory(ME)
                val made = mutableListOf<String>()
                val unsettled = mutableSetOf<String>()
                val checking = mutableSetOf<String>()
                repeat(30) {
                    val any = made.randomOrNull(rnd)
                    val op = if (any == null) 0 else rnd.nextInt(6)
                    if (op == 0) {
                        val id = random.note("${rnd.nextInt(3)}", null, SetHave(true))
                        made += id
                        unsettled += id
                    }
                    if (op == 1 && unsettled.remove(any)) random.settled(any!!)
                    if (op == 2) random.denied(any!!)
                    if (op == 3) random.resent(any!!)
                    if (op == 4) random.waits.checking(any!!.also(checking::add))
                    if (op == 5) random.waits.checked(any!!.also(checking::remove))
                    random.quiet.value shouldBe unsettled.isEmpty()
                    random.waits.checks.value shouldBe checking
                }
            }
        }
    }) {
    override fun isolationMode() = IsolationMode.InstancePerTest
}
