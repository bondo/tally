package dk.bjarkebjarke.tally.domain.connectivity

import dk.bjarkebjarke.tally.domain.list.UnsentUpdates
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.pair
import io.kotest.property.checkAll
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

// trace: M2-411 SYNC-01.4

private const val SECOND = 1_000L

/** How late the limit may be noticed: a change is dated within a second of when it was made. */
private const val SLACK = 1_000L

/** A write queue like Firestore's: a wait covers the writes queued at its call, and the flag says that any is left. */
private class Queue : UnsentUpdates {
    private val queued = MutableStateFlow(emptySet<Int>())
    private var writes = 0
    var fails = false

    /** The waits asked for: the library holds each till it is answered, also one that nobody waits for any more. */
    var waits = 0
        private set

    private val reports = MutableStateFlow(0)
    override val changes: Flow<Any> = reports

    /** A change that a listener reports, unless it changes nothing that one reads ([told] false). */
    fun write(told: Boolean = true): Int {
        val id = ++writes
        queued.value += id
        if (told) reports.value++
        return id
    }

    fun sent(id: Int) {
        queued.value -= id
    }

    override fun updates(): Flow<Boolean> = queued.map { it.isNotEmpty() }.distinctUntilChanged()

    override suspend fun awaitPendingWrites(): Boolean {
        waits++
        val covered = queued.value
        if (fails) return false
        queued.first { left -> left.none { it in covered } }
        return true
    }
}

/** The states of [Queue.overdue] as they come, the latest last. */
@OptIn(ExperimentalCoroutinesApi::class)
private fun TestScope.watch(queue: Queue): List<Boolean> {
    val seen = mutableListOf<Boolean>()
    backgroundScope.launch { queue.overdue.collect { seen += it } }
    runCurrent()
    return seen
}

/** M2-411 (#1942): the age of the oldest unsent change counts, not how long something has been unsent. */
@OptIn(ExperimentalCoroutinesApi::class)
class OverdueChangesTest :
    FunSpec({
        test("changes made each second, each sent after 1.5 s so that they overlap, are never overdue") {
            runTest {
                val queue = Queue()
                val seen = watch(queue)
                repeat(60) {
                    val id = queue.write()
                    backgroundScope.launch {
                        delay(SECOND * 3 / 2)
                        queue.sent(id)
                    }
                    advanceTimeBy(SECOND)
                }
                seen shouldBe listOf(false)
            }
        }

        test("one change unsent past the limit is overdue, also while newer ones are made and sent") {
            runTest {
                val queue = Queue()
                val seen = watch(queue)
                val stuck = queue.write()
                repeat(9) {
                    advanceTimeBy(SECOND)
                    queue.sent(queue.write())
                    queue.write()
                }
                seen shouldBe listOf(false)
                advanceTimeBy(SECOND + SLACK + 1)
                seen shouldBe listOf(false, true)
                // Some newer ones are sent, out of order for the fake: the old one is still out.
                (stuck + 1..stuck + 4).forEach(queue::sent)
                runCurrent()
                seen.last() shouldBe true
                queue.sent(stuck)
                (stuck + 5..stuck + 18).forEach(queue::sent)
                runCurrent()
                seen shouldBe listOf(false, true, false)
            }
        }

        test("it goes when the old change is sent although a young one is left, which turns overdue in its own time") {
            runTest {
                val queue = Queue()
                val seen = watch(queue)
                val old = queue.write()
                advanceTimeBy(WAITING_LIMIT_MS)
                val young = queue.write()
                advanceTimeBy(SLACK + 1)
                queue.sent(old)
                runCurrent()
                seen shouldBe listOf(false, true, false)
                advanceTimeBy(WAITING_LIMIT_MS)
                seen shouldBe listOf(false, true, false, true)
                queue.sent(young)
                runCurrent()
                seen shouldBe listOf(false, true, false, true, false)
            }
        }

        // Offline one change can wait for hours, and the library keeps every wait till the server answers (R1-01).
        test("an hour unsent with one change asks for one wait, and it still ends when the change is sent") {
            runTest {
                val queue = Queue()
                val seen = watch(queue)
                val id = queue.write()
                advanceTimeBy(3_600 * SECOND)
                queue.waits shouldBe 1
                queue.sent(id)
                runCurrent()
                seen shouldBe listOf(false, true, false)
            }
        }

        test("a change made while another is unsent is dated from when it was made") {
            runTest {
                val queue = Queue()
                val seen = watch(queue)
                val first = queue.write()
                advanceTimeBy(5 * SECOND)
                queue.write()
                advanceTimeBy(3 * SECOND)
                queue.sent(first)
                advanceTimeBy(WAITING_LIMIT_MS - 3 * SECOND - 1)
                seen shouldBe listOf(false)
                advanceTimeBy(SLACK + 2)
                seen shouldBe listOf(false, true)
            }
        }

        test("a change that raises no report but keeps the flag up is dated once the one before it is sent") {
            runTest {
                val queue = Queue()
                val seen = watch(queue)
                val first = queue.write()
                advanceTimeBy(SECOND)
                val untold = queue.write(told = false)
                advanceTimeBy(WAITING_LIMIT_MS)
                queue.sent(first)
                runCurrent()
                seen shouldBe listOf(false, true, false)
                advanceTimeBy(WAITING_LIMIT_MS + SLACK + 1)
                seen shouldBe listOf(false, true, false, true)
                queue.sent(untold)
                runCurrent()
                seen shouldBe listOf(false, true, false, true, false)
            }
        }

        test("waits that fail for a while are asked again, so a change still turns overdue") {
            runTest {
                val queue = Queue().apply { fails = true }
                val seen = watch(queue)
                queue.write()
                advanceTimeBy(30 * SECOND)
                queue.fails = false
                advanceTimeBy(WAITING_LIMIT_MS + SLACK + 1)
                seen shouldBe listOf(false, true)
            }
        }

        test("a wait that fails (the user changed, the instance ended) says nothing") {
            runTest {
                val queue = Queue().apply { fails = true }
                val seen = watch(queue)
                queue.write()
                advanceTimeBy(WAITING_LIMIT_MS * 3)
                seen shouldBe listOf(false)
            }
        }

        test("overdue exactly while some change is older than the limit, within a second") {
            checkAll(100, Arb.list(Arb.pair(Arb.int(0..4_000), Arb.int(0..25_000)), 1..12)) { plan ->
                runTest {
                    val queue = Queue()
                    var overdue = false
                    backgroundScope.launch { queue.overdue.collect { overdue = it } }
                    val madeAt = HashMap<Int, Long>()
                    backgroundScope.launch {
                        plan.forEach { (gap, takes) ->
                            delay(gap.toLong())
                            val id = queue.write()
                            madeAt[id] = testScheduler.currentTime
                            backgroundScope.launch {
                                delay(takes.toLong())
                                queue.sent(id)
                                madeAt.remove(id)
                            }
                        }
                    }
                    repeat(300) {
                        advanceTimeBy(337)
                        runCurrent()
                        val oldest = madeAt.values.maxOfOrNull { made -> testScheduler.currentTime - made } ?: 0
                        if (overdue) (oldest >= WAITING_LIMIT_MS) shouldBe true
                        if (oldest > WAITING_LIMIT_MS + SLACK) overdue shouldBe true
                    }
                }
            }
        }
    })
