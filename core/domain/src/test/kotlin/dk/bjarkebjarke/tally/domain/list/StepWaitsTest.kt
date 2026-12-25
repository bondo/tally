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
        val noted = { item: ListItem, change: HistoryChange ->
            history.note(item.id, item, change).also(history::settled)
        }
        val tick = noted(bread, SetHave(true))
        val removal = noted(milk, Remove(milk.kept(Instant.EPOCH), mine = true))
        val next = { history.stacks().next(redo = false)?.id }

        // Finding 4 of the code review on #1207: the tap took the tick of Bread back.
        test("a tap waits while a refused removal is checked, and then goes to that removal, sent again") {
            runTest {
                history.denied(removal)
                history.waits.checking(removal)
                history.seen { listOf(milk.copy(have = true, updatedBy = "anna")) } // back, as she ticked it
                var tapped: String? = null
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    history.quiet.first { it }
                    tapped = next()
                }
                next() shouldBe tick
                tapped shouldBe null
                history.resent(removal)
                tapped shouldBe null // what follows the denial is not done yet
                history.waits.checked(removal)
                tapped shouldBe removal
            }
        }

        test("a refused write that is not sent again is waited for too, and the step before it is next after that") {
            history.denied(removal)
            history.quiet.value shouldBe true // as with no read of the server to come
            history.waits.checking(removal)
            history.quiet.value shouldBe false
            repeat(2) {
                // the second time: nothing left to end
                history.waits.checked(removal)
                history.quiet.value shouldBe true
            }
            next() shouldBe tick
        }

        test("a Redo that a new change of mine ended is not offered to a tap that waited for that change") {
            val undo = history.note("Milk", null, Add(milk.kept(Instant.EPOCH)), undoes = removal)
            history.settled(undo)
            val change = noted(bread, SetHave(false))
            history.denied(change)
            history.waits.checking(change)
            history.stacks().next(redo = true)?.id shouldBe removal // while the change is no step
            history.quiet.value shouldBe false
            history.resent(change)
            history.waits.checked(change)
            history.stacks().next(redo = true) shouldBe null
        }

        test("a tap that waits goes on when the list is closed or the user signs out, as no answer may come") {
            for (ended in listOf<OpenHistories.() -> Unit>({ end("l1") }, { clear() })) {
                val all = OpenHistories()
                val open = listOf("l1", "l2").map { all.begin(ME, it) }
                val ids = open.map { it.note("Milk", milk, SetHave(true)) }
                open.first().waits.checking(ids.first())
                all.ended()
                open.map { it.quiet.value } shouldBe listOf(true, all.of(ME, "l2") == null) // open still: it waits
                open.first().settled(ids.first()) // late, with the check still to come
                open.first().quiet.value shouldBe true
            }
        }

        test("random orders of answers: quiet when every write is settled and no refused one is being checked") {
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
                    random.quiet.value shouldBe (unsettled.isEmpty() && checking.isEmpty())
                }
            }
        }
    }) {
    override fun isolationMode() = IsolationMode.InstancePerTest
}
