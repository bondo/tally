package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.HistoryChange.Add
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Remove
import dk.bjarkebjarke.tally.domain.list.HistoryChange.SetHave
import io.kotest.assertions.withClue
import io.kotest.core.spec.IsolationMode
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import java.time.Instant
import kotlin.random.Random

// trace: M2-321 ITEM-06.3
// trace: M3-28 ITEM-06.3
// trace: M3-28.1 ITEM-06.3
// trace: M3-25.5 ITEM-08.15

private const val ME = "me"

/** What a tap on Undo waits for, on a history with my tick of Bread and then my removal of Milk, both settled. */
class StepWaitsTest :
    FunSpec({
        val (bread, milk) =
            listOf("Bread", "Milk").map { ListItem(it, it, false, null, null, ME, Instant.EPOCH, Instant.EPOCH, ME) }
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

        test("a Redo is not of the step before a refused Undo, and an Undo not of the one before a refused Redo") {
            back()
            val untick = change(bread, SetHave(false), tick, null).also { refused(it) }
            val redo = StepTap(history, redo = true)
            checked(untick, false)
            (redo.next?.id to redo.lost) shouldBe (removal to "Bread")
            val again = change(milk, Remove(milk.kept(Instant.EPOCH), mine = true), null, removal)
            refused(again)
            val undo = StepTap(history, redo = false)
            checked(again, false)
            (undo.next?.id to undo.lost) shouldBe (tick to "Milk")
        }

        test("a tap is of a change that was refused for good though my Undo of it, and my Redo, landed") {
            refused(removal)
            back()
            val redo = StepTap(history, redo = true)
            change(milk, Remove(milk.kept(Instant.EPOCH), mine = true), null, removal)
            val undo = StepTap(history, redo = false)
            checked(removal, false)
            listOf(redo, undo).map { it.known to it.lost } shouldBe List(2) { true to "Milk" }
        }

        test("an Undo that waits leaves a Redo tapped after it, and a Redo what the snackbar's Undo brought back") {
            val redo = StepTap(history, redo = true).also { it.waiting() }
            back()
            redo.next shouldBe null
            val undo = StepTap(history, redo = false)
            val later = StepTap(history, redo = true)
            later.wrote(change(milk, Remove(milk.kept(Instant.EPOCH), mine = true), null, removal))
            undo.next shouldBe null
        }

        test("a change made after the tap is not taken back, but the step that an Undo tapped before gave a Redo is") {
            val undo = StepTap(history, redo = false)
            val tap = StepTap(history, redo = false)
            val redo = StepTap(history, redo = true)
            undo.wrote(back())
            tap.next?.id shouldBe tick // the tap after another one
            redo.next?.id shouldBe removal
            tap.waiting()
            change(bread, SetHave(false), null, null)
            tap.waiting()
            tap.next shouldBe null
        }

        test("a tap is of the change I made just before it, though that is noted only after the tap") {
            val tap = StepTap(history, redo = false)
            val late = change(bread, SetHave(false), null, null)
            tap.next?.id shouldBe late // S3-01 of #1620: it was null
            refused(late)
            tap.waiting()
            checked(late, false)
            tap.lost shouldBe "Bread"
        }

        test("a tap that waits is of the newest step, also when an older one came back just before it began to wait") {
            val undo = back()
            val late = change(bread, SetHave(false), null, null)
            val tap = StepTap(history, redo = false)
            listOf(undo, late).forEach { refused(it) }
            checked(undo, false)
            tap.waiting()
            checked(late, false)
            tap.lost shouldBe "Bread" // S4-01 and R4-01 of #1620: it was null, and next the removal of Milk
        }

        test("a refused change that I took back already does not hold up the step before it") {
            back()
            refused(removal)
            val tap = StepTap(history, redo = false)
            tap.known shouldBe true
            checked(removal, false)
            listOf(tap.lost, tap.next?.id) shouldBe listOf(null, tick)
        }

        test("a tap goes to the step that a refused Undo gave back") {
            val before = history.stacks().undo.last()
            val undo = back().also { refused(it) }
            val tap = StepTap(history, redo = false)
            tap.known shouldBe false
            checked(undo, false)
            (tap.next to tap.lost) shouldBe (before to null)
        }

        test("a tap that waits goes on when the list is closed or the user signs out, as no answer may come") {
            for (ended in listOf<OpenHistories.() -> Unit>({ end("l1") }, { clear() })) {
                val all = OpenHistories()
                val (history, other) = listOf("l1", "l2").map { all.begin(ME, it) }
                val (id, _) = listOf(history, other).map { it.note("Milk", milk, SetHave(true)) }
                history.waits.checking(id)
                all.ended()
                other.quiet.value shouldBe (all.of(ME, "l2") == null) // open still: it waits
                repeat(2) {
                    history.run { quiet.value to waits.checks.value } shouldBe (true to emptySet())
                    history.settled(id) // late, as is this
                    history.waits.checking(id)
                }
            }
        }

        test("two taps at once: the second is of the step below the first one's, also when that is refused for good") {
            val newer = change(bread, SetHave(false), null, null)
            refused(removal)
            val taps = List(2) { StepTap(history, redo = false) }
            taps.first().let { it.known to it.next?.id } shouldBe (true to newer) // no wait, R1-04 of #1620
            change(bread, SetHave(true), newer, null)
            taps.last().known shouldBe false
            checked(removal, false)
            taps.last().lost shouldBe "Milk"
        }

        // It is the turn of this tap till this is cancelled; it may pass over a step in it.
        fun CoroutineScope.held(
            tap: StepTap,
            passes: Boolean = false,
        ) = launch(start = CoroutineStart.UNDISPATCHED) {
            tap.inTurn {
                if (passes) tap.skips(history.stacks().undo.last()) shouldBe true
                awaitCancellation()
            }
        }

        // The step it comes to in its turn.
        fun CoroutineScope.nextOf(tap: StepTap) =
            async(start = CoroutineStart.UNDISPATCHED) {
                var next: String? = null
                tap.inTurn { ItemStep.Nothing.also { next = tap.next?.id } }
                next
            }

        test("taps on one list take turns, an Undo with a Redo too, and not with those on another list") {
            val first = held(StepTap(history, redo = false))
            val redo = nextOf(StepTap(history, redo = true))
            nextOf(StepTap(OpenHistory(ME), redo = false)).isCompleted shouldBe true
            redo.isCompleted shouldBe false
            first.cancel()
            redo.await() shouldBe null
        }

        // R1-01 and S1-01 of #1791: what I did just before the taps is noted while the second one waits.
        for ((passes, early) in listOf(false to false, true to false, true to true)) {
            test("a tap in the queue takes what is noted then, unless the one ahead passes: $passes, before: $early") {
                val ahead = StepTap(history, redo = false).also { it.waiting() } // as for a check
                val first = held(ahead, passes && early)
                val next = nextOf(StepTap(history, redo = false))
                if (passes && !early) ahead.skips(history.stacks().undo.last()) shouldBe true
                val late = change(bread, SetHave(false), null, null)
                first.cancel()
                next.await() shouldBe if (passes) null else late
            }
        }

        test("a tap that is cancelled in its turn or in the queue gives that up") {
            val passing = held(StepTap(history, redo = false), passes = true)
            nextOf(StepTap(history, redo = false)).cancelAndJoin()
            passing.cancelAndJoin()
            val first = held(StepTap(history, redo = false))
            val next = nextOf(StepTap(history, redo = false))
            val late = change(bread, SetHave(false), null, null)
            first.cancel()
            next.await() shouldBe late
        }

        test("a change passed over and then refused is not what a tap in the queue is of either") {
            val (ahead, queued) = List(2) { StepTap(history, redo = false) }
            val first = held(ahead)
            val next = nextOf(queued)
            ahead.skips(history.stacks().undo.last()) shouldBe true
            history.denied(removal)
            queued.lost shouldBe null
            first.cancel()
            next.await() shouldBe tick
        }

        test("in its turn a tap asks again once all is settled, and gives the turn away when a refusal is checked") {
            val tap = StepTap(history, redo = false)
            var asked = 0
            val late = history.note(bread.id, bread, SetHave(false))
            val answer =
                async(start = CoroutineStart.UNDISPATCHED) {
                    tap.inTurn {
                        if (++asked == 2) refused(late)
                        null
                    }
                }
            asked shouldBe 0
            history.settled(late)
            answer.await() shouldBe null
            asked shouldBe 2
            tap.known shouldBe false
            nextOf(StepTap(history, redo = false)).isCompleted shouldBe true
        }

        test("of two refused changes the newest tells what a tap is of, also while the other is checked") {
            refused(tick)
            refused(removal)
            val tap = StepTap(history, redo = false)
            checked(removal, false)
            (tap.known to tap.lost) shouldBe (true to "Milk")
        }

        // The item is out of the phone's copy till its add is sent again: the step would be dropped for good.
        for ((redo, again) in listOf(false, true).flatMap { listOf(it to true, it to false) }) {
            test(
                "a tap on a move waits while the refused add of its item is checked, Redo: $redo, sent again: $again",
            ) {
                val eggs = milk.copy(id = "Eggs", name = "Eggs")
                val add = change(eggs, Add(eggs.kept(null)), null, null)
                val move = history.moved(HandMove(eggs, mapOf("Eggs" to "V"), emptySet(), before = null))
                if (redo) history.moved(HandMove(eggs, emptyMap(), setOf("Eggs"), before = "V"), undoes = move)
                refused(add)
                val tap = StepTap(history, redo)
                tap.known shouldBe false
                checked(add, again)
                history.waits.landed(add)
                listOf(tap.known, tap.lost, tap.next?.id) shouldBe listOf(true, null, move)
                // Lost with its add, it ends the tap, which was of this move and not of an older change (M2-321).
                val step = checkNotNull(tap.next)
                history.plan(step, null, null, 0) shouldBe StepPlan.ChangedSince
                tap.skips(step) shouldBe false
                val later = StepTap(history, redo = false)
                later.skips(step) shouldBe true
            }
        }

        // Taken out, a place that the server has already would come back in the phone's copy (M2.md K16).
        test("the Undo of a first move waits till the add of its item, sent again after it, is there") {
            val eggs = milk.copy(id = "Eggs", name = "Eggs")
            val add = change(eggs, Add(eggs.kept(null)), null, null)
            val move = { from: String?, to: String?, undoes: String? ->
                history.moved(HandMove(eggs, listOfNotNull(to).associateBy { "Eggs" }, emptySet(), from), undoes)
            }
            val known = { redo: Boolean -> StepTap(history, redo).known }
            val first = move(null, "V", null)
            repeat(2) {
                // the second time it is refused once more
                refused(add)
                checked(add, true)
                known(false) shouldBe false
            }
            val second = move("V", "U", null)
            known(false) shouldBe true // it puts a place back
            move("U", "V", second)
            known(false) shouldBe false
            history.waits.landed(add)
            known(false) shouldBe true
            move("V", null, first)
            refused(add)
            checked(add, true)
            known(true) shouldBe true
        }

        test("the Undo of a first move does not wait for an add sent again before it, of a known time, or lost") {
            for ((time, late) in listOf(null to false, Instant.EPOCH to true, null to true)) {
                val id = "Eggs $time $late"
                val eggs = milk.copy(id = id, name = id)
                val add = change(eggs, Add(eggs.kept(time)), null, null)
                val move = { history.moved(HandMove(eggs, mapOf(id to "V"), emptySet(), before = null)) }
                if (late) move()
                refused(add)
                checked(add, true)
                if (!late) move()
                val lost = late && time == null
                withClue(id) { StepTap(history, redo = false).known shouldBe !lost }
                history.denied(add)
                withClue(id) { StepTap(history, redo = false).known shouldBe true }
            }
        }

        test("no waiting tap is woken when a change is sent again, only once that is checked") {
            refused(removal)
            val before = history.waits.changes.value
            history.resent(removal)
            history.waits.changes.value shouldBe before
        }

        test("random moves and answers to an add: a tap on a move waits just as long as it must") {
            var (checks, lates, free) = Triple(0, 0, 0)
            checkAll(300, Arb.long()) { seed ->
                val rnd = Random(seed)
                val random = OpenHistory(ME)
                val add = random.note("Milk", null, Add(milk.kept(null))).also(random::settled)
                var place: String? = null
                val move = { to: String?, undoes: String?, redoes: String? ->
                    random.moved(
                        HandMove(milk, listOfNotNull(to).associateBy { "Milk" }, emptySet(), place),
                        undoes,
                        redoes,
                    )
                    place = to
                }
                var (checking, late, answered) = Triple(false, false, false)
                repeat(25) { n ->
                    val redo = rnd.nextBoolean()
                    val step = StepTap(random, redo).takeIf { it.known }?.next
                    val change = step?.change as? HistoryChange.Move
                    when (rnd.nextInt(12)) {
                        0, 1 -> {
                            move("V$n", null, null)
                        }

                        2, 3, 4, 5 -> {
                            if (change != null) move(change.before, step.id.takeIf { !redo }, step.id.takeIf { redo })
                        }

                        6, 7 -> {
                            if (!answered && !checking) {
                                random.denied(add)
                                random.waits.checking(add)
                                checking = true
                                late = false
                            }
                        }

                        8, 9, 10 -> {
                            if (checking) {
                                val again = rnd.nextInt(8) > 0
                                if (again) random.resent(add)
                                random.waits.checked(add)
                                checking = false
                                late = again && random.entries.size > 1
                                answered = !again // lost
                            }
                        }

                        else -> {
                            if (!checking && !answered) {
                                random.waits.landed(add)
                                late = false
                                answered = true
                            }
                        }
                    }
                    for (way in listOf(false, true)) {
                        val next = random.stacks().next(way)?.change as? HistoryChange.Move ?: continue
                        val back = late && next.before == null
                        StepTap(random, way).known shouldBe !(checking || back)
                        if (checking) {
                            checks++
                        } else if (back) {
                            lates++
                        } else {
                            free++
                        }
                    }
                }
            }
            (checks > 500 && lates > 150 && free > 2000) shouldBe true
        }

        test("a tap waits for no add once the history is not used any more") {
            val eggs = milk.copy(id = "Eggs", name = "Eggs")
            val add = change(eggs, Add(eggs.kept(null)), null, null)
            history.moved(HandMove(eggs, mapOf("Eggs" to "V"), emptySet(), before = null))
            refused(add)
            checked(add, true)
            val tap = StepTap(history, redo = false)
            tap.known shouldBe false
            history.waits.end()
            tap.known shouldBe true
        }

        test("a tap on a move does not wait for a refused change that leaves its item, or for one of another item") {
            history.moved(HandMove(bread, mapOf("Bread" to "V"), emptySet(), before = null))
            listOf(tick, back()).forEach { refused(it) }
            StepTap(history, redo = false).known shouldBe true
        }

        test("random changes, answers and taps: no tap comes to a step older than one it saw refused since") {
            var (taken, lost) = 0 to 0
            var (passed, ended) = 0 to 0
            checkAll(500, Arb.long()) { seed ->
                val rnd = Random(seed)
                val random = OpenHistory(ME)
                val (unsettled, checking) = List(2) { mutableSetOf<String>() }
                val taps = mutableListOf<Pair<StepTap, List<HistoryStep>>>()
                val answered = mutableMapOf<StepTap, MutableSet<String>>() // since each tap, of its steps not passed
                repeat(40) { _ ->
                    val any = random.entries.randomOrNull(rnd)?.id
                    val op = if (any == null) 0 else rnd.nextInt(9)
                    val redo = rnd.nextInt(3) == 0
                    val (tap, saw) = taps.randomOrNull(rnd) ?: (null to emptyList())
                    if (tap?.known == false) tap.waiting()
                    val step = tap?.takeIf { it.known && it.lost == null }?.next
                    if (op == 0) unsettled += random.note("${rnd.nextInt(3)}", null, SetHave(true))
                    if (op == 1 && unsettled.remove(any)) random.settled(any!!)
                    if (op == 2 && any !in checking) random.denied(any!!)
                    if (op == 3 && any in random.denied) random.waits.checking(any!!.also(checking::add))
                    if (op == 4 && any in checking) random.resent(any!!)
                    if (op == 5 && any in checking) answered.values.forEach { it += any!! }
                    if (op == 5) random.waits.checked(any!!.also(checking::remove))
                    if (op == 6) {
                        val whole = random.stacks(random.denied - checking)
                        taps += StepTap(random, redo) to if (redo) whole.redo else whole.undo
                        answered[taps.last().first] = mutableSetOf()
                    }
                    if (op == 7 && step != null) {
                        val refused = random.denied - checking
                        val newer = saw.filter { it.last.id > step.last.id }
                        newer.none { it.id in refused || it.last.id in refused } shouldBe true
                        val undo = step.id.takeIf { !tap.redo }
                        val id = random.note("0", null, SetHave(false), undo, step.id.takeIf { tap.redo })
                        unsettled += id.also(tap::wrote)
                        taken++
                    }
                    val meant = op < 7 && step?.id in answered[tap].orEmpty() // seldom, so at any such operation
                    if (step != null && (op == 8 || meant)) {
                        random.plan(step, null, null, 0) shouldBe StepPlan.ChangedSince
                        val since = answered.getValue(tap)
                        val goesOn = tap.skips(step)
                        goesOn shouldBe (step.id !in since && step.last.id !in since)
                        taps.remove(tap to saw)
                        if (goesOn) taps += tap to saw.filter { it.id != step.id }
                        if (goesOn) passed++ else ended++
                    }
                    if (tap?.lost != null) lost++
                    random.quiet.value shouldBe unsettled.isEmpty()
                    random.waits.checks.value shouldBe checking
                }
            }
            (taken > 200 && lost > 500 && passed > 200 && ended > 5) shouldBe true
        }
    }) {
    override fun isolationMode() = IsolationMode.InstancePerTest
}
