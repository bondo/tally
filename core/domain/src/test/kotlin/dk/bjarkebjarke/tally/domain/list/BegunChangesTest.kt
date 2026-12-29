package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.HistoryChange.SetHave
import io.kotest.core.spec.IsolationMode
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import java.time.Instant
import kotlin.random.Random

// trace: M2-321.1.1 ITEM-06.3

private const val ME = "me"

/** A change of mine that began just before a tap on Undo or Redo, and is noted only after it, as it reads the copy. */
class BegunChangesTest :
    FunSpec({
        val milk = ListItem("Milk", "Milk", false, null, null, ME, Instant.EPOCH, Instant.EPOCH, ME)
        val all = OpenHistories()
        val history = all.begin(ME, "l1")
        val tick = { id: String ->
            history.note(id, milk.copy(id = id, name = id), SetHave(true)).also(history::settled)
        }
        tick("Bread")
        val refused = tick("Milk")

        /** What I do to the item [id]: begun, and noted once [read] is answered with true. */
        fun CoroutineScope.begin(
            id: String,
            read: CompletableDeferred<Boolean>,
            of: OpenHistory = history,
        ) = async(start = CoroutineStart.UNDISPATCHED) {
            of.waits.making { if (read.await()) tick(id) else null }
        }

        /** The tap goes on, as far as it can before it waits for what follows a refusal. */
        fun CoroutineScope.goOn(tap: StepTap) =
            launch(start = CoroutineStart.UNDISPATCHED) {
                tap.begun()
                if (!tap.known) tap.waiting()
            }

        fun refuse() {
            history.denied(refused)
            history.waits.checking(refused)
        }

        for (redo in listOf(false, true)) {
            test("a tap that has to wait for a refused change is of the one I began just before it, Redo: $redo") {
                refuse()
                val read = CompletableDeferred<Boolean>()
                val change = begin("Eggs", read)
                val tap = StepTap(history, redo)
                val going = goOn(tap)
                going.isCompleted shouldBe false
                read.complete(true)
                val noted = change.await()
                going.join()
                tap.known shouldBe true // no wait for the refused one: the newer change is the step, or ends the Redo
                tap.next?.id shouldBe noted.takeUnless { redo }
                tap.lost shouldBe null
            }
        }

        test("that change is what the tap is of, also when it is refused for good before the tap has its turn") {
            val read = CompletableDeferred<Boolean>()
            val change = begin("Eggs", read)
            val tap = StepTap(history, redo = false)
            val going = goOn(tap)
            read.complete(true)
            val noted = checkNotNull(change.await())
            going.join()
            history.denied(noted)
            tap.lost shouldBe "Eggs" // not the step before it
        }

        test("a tap goes to the step before a change that came to nothing, or that was cancelled") {
            for (cancelled in listOf(false, true)) {
                val read = CompletableDeferred<Boolean>()
                val change = begin("Eggs", read)
                val tap = StepTap(history, redo = false)
                val going = goOn(tap)
                going.isCompleted shouldBe false
                if (cancelled) change.cancelAndJoin() else read.complete(false)
                going.join()
                tap.next?.id shouldBe refused
            }
        }

        test("a tap waits no longer for a change that failed") {
            val read = CompletableDeferred<Unit>()
            val change =
                async(start = CoroutineStart.UNDISPATCHED) { runCatching { history.waits.making { read.await() } } }
            val tap = StepTap(history, redo = false)
            val going = goOn(tap)
            going.isCompleted shouldBe false
            read.completeExceptionally(IllegalStateException())
            change.await().isFailure shouldBe true
            going.join()
            tap.next?.id shouldBe refused
        }

        test("a tap waits for every change I began before it, not for one I began after it") {
            val reads = List(3) { CompletableDeferred<Boolean>() }
            val before = reads.take(2).mapIndexed { i, read -> begin("$i", read) }
            val tap = StepTap(history, redo = false)
            val after = begin("Eggs", reads.last())
            val going = goOn(tap)
            reads[1].complete(true)
            before[1].await()
            going.isCompleted shouldBe false
            reads[0].complete(true)
            val last = before[0].await()
            going.join()
            tap.next?.id shouldBe last // in the order in which they were noted
            tap.waiting()
            reads.last().complete(true)
            after.await()
            tap.next shouldBe null // it leaves that one alone once it waits, as it does what is noted from then on
        }

        for (during in listOf(false, true)) {
            test("a tap that met a refused change leaves alone what is noted after it waited, met then: $during") {
                if (!during) refuse()
                val read = CompletableDeferred<Boolean>()
                val change = begin("Eggs", read)
                val tap = StepTap(history, redo = false)
                val going = goOn(tap)
                if (during) refuse()
                yield()
                read.complete(true)
                val noted = change.await()
                going.join()
                tap.next?.id shouldBe noted
                tick("Bread")
                tap.next shouldBe null // R1-01 of #1861: it was the tick
            }

            test("so does a tap when the one ahead of it passes over a change, while it waits: $during") {
                val ahead = StepTap(history, redo = false)
                val passes = CompletableDeferred<Unit>()
                val passing =
                    launch(start = CoroutineStart.UNDISPATCHED) {
                        ahead.inTurn {
                            passes.await()
                            ahead.skips(history.stacks().undo.last()) shouldBe true
                            ItemStep.Nothing
                        }
                    }
                val read = CompletableDeferred<Boolean>()
                val change = begin("Eggs", read)
                if (!during) ahead.skips(history.stacks().undo.last()) shouldBe true
                val tap = StepTap(history, redo = false)
                val going = goOn(tap)
                if (during) {
                    passes.complete(Unit)
                    passing.join()
                }
                read.complete(true)
                val noted = change.await()
                going.join()
                tap.next?.id shouldBe noted
                tick("Bread")
                tap.next shouldBe null
                passing.cancelAndJoin()
            }
        }

        test("a change passed over while a tap waits, and then refused, is not what that tap is of") {
            val read = CompletableDeferred<Boolean>()
            val change = begin("Eggs", read)
            val tap = StepTap(history, redo = false)
            val going = goOn(tap)
            val step = history.stacks().undo.last()
            history.plan(step, null, null, 0) shouldBe StepPlan.ChangedSince
            StepTap(history, redo = false).skips(step) shouldBe true
            history.denied(refused)
            read.complete(false)
            change.await()
            going.join()
            tap.lost shouldBe null
            tap.next?.last?.itemId shouldBe "Bread"
        }

        test("a tap with nothing begun before it goes on at once and is of the newest change") {
            val tap = StepTap(history, redo = false)
            goOn(tap).isCompleted shouldBe true
            val late = tick("Eggs")
            tap.next?.id shouldBe late
        }

        test("a change of another list does not hold up a tap") {
            begin("Eggs", CompletableDeferred(true), of = all.begin(ME, "l2")).await()
            val other = begin("Eggs", CompletableDeferred(), of = all.begin(ME, "l2"))
            goOn(StepTap(history, redo = false)).isCompleted shouldBe true
            other.cancelAndJoin()
        }

        for ((name, ended) in listOf<Pair<String, OpenHistories.() -> Unit>>(
            "closed" to { end("l1") },
            "out" to { clear() },
        )) {
            test("a tap goes on when the list is closed or I sign out, though the change is not noted: $name") {
                val change = begin("Eggs", CompletableDeferred())
                val going = goOn(StepTap(history, redo = false))
                going.isCompleted shouldBe false
                all.ended()
                going.join()
                val late = begin("Eggs", CompletableDeferred())
                goOn(StepTap(history, redo = false)).isCompleted shouldBe true
                listOf(change, late).forEach { it.cancelAndJoin() }
            }
        }

        test("two taps right after a change are of it and of the step before it") {
            val read = CompletableDeferred<Boolean>()
            val change = begin("Eggs", read)
            val taps = List(2) { StepTap(history, redo = false) }
            val going = taps.map { goOn(it) }
            read.complete(true)
            val noted = change.await()
            going.forEach { it.join() }
            taps.first().next?.id shouldBe noted
            val undo = history.note("Eggs", milk, SetHave(false), undoes = noted).also(taps.first()::wrote)
            history.settled(undo)
            taps.last().next?.id shouldBe refused
        }

        test("random orders: a tap is of the newest change I began before it, whatever is refused, or begun since") {
            var checking = 0
            checkAll(500, Arb.long()) { seed ->
                val rnd = Random(seed)
                val random = OpenHistory(ME)
                val note = { random.note("${rnd.nextInt(3)}", null, SetHave(true)).also(random::settled) }
                val old = List(1 + rnd.nextInt(3)) { note() }
                old.filter { rnd.nextBoolean() }.forEach {
                    random.denied(it)
                    random.waits.checking(it)
                }
                val change = {
                    val read = CompletableDeferred<Unit>()
                    read to
                        async(
                            start = CoroutineStart.UNDISPATCHED,
                        ) { random.waits.making { read.await().run { note() } } }
                }
                val before = List(1 + rnd.nextInt(3)) { change() }
                val tap = StepTap(random, redo = false)
                val met = !tap.known // the newest change was refused
                val going = goOn(tap)
                val since = List(rnd.nextInt(3)) { change() }
                var newest = ""
                before.shuffled(rnd).forEach { (read, made) ->
                    going.isCompleted shouldBe false
                    read.complete(Unit)
                    newest = made.await()
                }
                going.join()
                if (random.waits.checks.value
                        .isNotEmpty()
                ) {
                    checking++
                }
                (tap.known to tap.lost) shouldBe (true to null)
                tap.next?.id shouldBe newest
                since.forEach { (read, made) ->
                    read.complete(Unit)
                    val late = made.await()
                    tap.next?.id shouldBe late.takeUnless { met } // else as of any tap that does not wait
                }
            }
            (checking > 200) shouldBe true
        }
    }) {
    override fun isolationMode() = IsolationMode.InstancePerTest
}
