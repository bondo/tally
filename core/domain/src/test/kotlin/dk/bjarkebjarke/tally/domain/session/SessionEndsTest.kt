package dk.bjarkebjarke.tally.domain.session

import dk.bjarkebjarke.tally.domain.account.DeletionMarkerLocalUserData
import dk.bjarkebjarke.tally.domain.list.QueuedChange
import dk.bjarkebjarke.tally.domain.list.QueuedChangeStore
import dk.bjarkebjarke.tally.domain.list.QueuedRecord
import dk.bjarkebjarke.tally.domain.list.Wanted
import dk.bjarkebjarke.tally.testing.FakeAuthentication
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeDeletionMarker
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import dk.bjarkebjarke.tally.testing.FakeLocalUserData
import dk.bjarkebjarke.tally.testing.FakeQueuedChangeStore
import dk.bjarkebjarke.tally.testing.FakeSessionNoteStore
import dk.bjarkebjarke.tally.testing.FakeSessionState
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.enum
import io.kotest.property.checkAll
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

// trace: M2-374.1 AUTH-02.2 AUTH-02.3

/** What the phone had queued when the session ended. */
private enum class Queue { Empty, Answered, OnlyRefused, Unanswered, RefusedAndUnanswered }

private val Queue.unsent get() = this == Queue.Unanswered || this == Queue.RefusedAndUnanswered

private fun told(queue: Queue) = if (queue.unsent) SessionNote.EndedUnsentLost else SessionNote.Ended

/** What stays on the phone when a process stops. */
private class Disk {
    val notes = FakeSessionNoteStore()
    val marker = FakeDeletionMarker()
    val queue = FakeQueuedChangeStore()
}

/** One process on [disk], as SessionModule builds it: its session, sign-out and signed-out cleanup. */
@OptIn(ExperimentalCoroutinesApi::class)
private class Process(
    private val test: TestScope,
    val disk: Disk,
    signedIn: Boolean?,
) {
    private val scope: CoroutineScope = test.backgroundScope + SupervisorJob(test.backgroundScope.coroutineContext.job)
    val session = FakeSessionState(signedIn)
    val record = QueuedRecord(disk.queue, scope)
    val firestore = FakeLocalUserData()
    private val untold = mutableListOf<() -> Unit>() // a message never shown, so never run
    private val copy =
        object : LocalUserData by firestore {
            override suspend fun clear() = firestore.clear() && record.clear()
        }
    val userData = DeletionMarkerLocalUserData(SessionNoteLocalUserData(copy, disk.notes), disk.marker)
    val ends = SessionEnds(disk.notes, { disk.marker.uid() != null }, record::unanswered)
    private val firebase =
        object : Authentication by FakeAuthentication() {
            override fun signOut() {
                session.signedIn = false
            }
        }
    val signOut = SignOut(FakeConnectivity(online = false), userData, firebase, FakeGoogleCredentials(), scope)

    init {
        SignedOutCleanup(session, userData, scope, ends).start()
        test.runCurrent()
    }

    fun queue(queue: Queue) {
        if (queue == Queue.OnlyRefused || queue == Queue.RefusedAndUnanswered) {
            record.queued("l", "refused", Wanted())
            untold += record.refused("l", "refused")
        }
        if (queue.unsent) record.queued("l", "unsent", Wanted())
        if (queue == Queue.Answered) record.answered(record.queued("l", "sent", Wanted()))
        test.runCurrent()
    }

    fun session(signedIn: Boolean) {
        session.signedIn = signedIn
        test.runCurrent()
    }

    suspend fun told() = ends.told().first()

    fun stop() = scope.cancel()
}

@OptIn(ExperimentalCoroutinesApi::class)
class SessionEndsTest :
    FunSpec({
        test("a session that nobody ended here is told of, with the unsent changes only when there were any") {
            checkAll(Arb.enum<Queue>()) { queue ->
                runTest {
                    val phone = Process(this, Disk(), signedIn = true)
                    phone.queue(queue)
                    phone.told() shouldBe null
                    phone.session(signedIn = false)
                    phone.told() shouldBe told(queue)
                    phone.disk.queue.changes shouldBe emptyList()
                }
            }
        }

        test("a sign-out here is never told of, whatever was unsent") {
            checkAll(Arb.enum<Queue>()) { queue ->
                runTest {
                    val phone = Process(this, Disk(), signedIn = true)
                    phone.queue(queue)
                    phone.signOut.discardingUnsentChanges() shouldBe SignOutResult.SignedOut
                    runCurrent()
                    phone.told() shouldBe null
                    phone.disk.notes.saved.value shouldBe null
                }
            }
        }

        test("a sign-out that failed ended nothing: the session that then ends by itself is told of") {
            runTest {
                val phone = Process(this, Disk(), signedIn = true)
                phone.firestore.failNextClears = 1
                phone.signOut.discardingUnsentChanges() shouldBe SignOutResult.Failed
                phone.session(signedIn = false)
                phone.told() shouldBe SessionNote.Ended
            }
        }

        test("a sign-out that failed at the marker closed the note: the next signed-in start opens it again") {
            runTest {
                val phone = Process(this, Disk(), signedIn = true)
                phone.disk.marker.deleteFails = true
                phone.signOut.discardingUnsentChanges() shouldBe SignOutResult.Failed
                phone.disk.notes.saved.value shouldBe null
                phone.stop()
                val next = Process(this, phone.disk, signedIn = true)
                next.session(signedIn = false)
                next.told() shouldBe SessionNote.Ended
            }
        }

        test("the deletion of the account here is never told of, whichever comes first: its steps or the cleanup") {
            checkAll(Arb.enum<Queue>(), Arb.boolean(), Arb.boolean()) { queue, cleanupFirst, clearFails ->
                runTest {
                    val phone = Process(this, Disk(), signedIn = true)
                    phone.queue(queue)
                    phone.disk.marker.save("me")
                    phone.firestore.failNextClears = if (clearFails) 1 else 0
                    phone.session.signedIn = false // Firebase signs out with the Auth user
                    if (cleanupFirst) runCurrent()
                    phone.signOut.discardingUnsentChanges(accountDeleted = true)
                    runCurrent()
                    phone.told() shouldBe null
                }
            }
        }

        test("a session that ended as the process stopped, before the cleanup saw it, is told of at the next start") {
            checkAll(Arb.enum<Queue>()) { queue ->
                runTest {
                    val stopped = Process(this, Disk(), signedIn = true)
                    stopped.queue(queue)
                    stopped.stop()
                    Process(this, stopped.disk, signedIn = false).told() shouldBe told(queue)
                }
            }
        }

        test("a deletion that the process stopped in is not told of at the next start") {
            runTest {
                val stopped = Process(this, Disk(), signedIn = true)
                stopped.disk.marker.save("me")
                stopped.stop()
                Process(this, stopped.disk, signedIn = false).told() shouldBe null
            }
        }

        test("it is noted before the copy goes, and stays over any number of starts until someone signs in") {
            checkAll(Arb.enum<Queue>(), Arb.boolean()) { queue, clearFails ->
                runTest {
                    val first = Process(this, Disk(), signedIn = true)
                    first.queue(queue)
                    first.firestore.clearGate = CompletableDeferred()
                    first.session(signedIn = false)
                    first.told() shouldBe told(queue)
                    first.stop() // while it clears
                    repeat(2) {
                        val next = Process(this, first.disk, signedIn = null)
                        next.told() shouldBe told(queue) // before the cleanup saw anything
                        next.firestore.clearFails = clearFails
                        next.session(signedIn = false)
                        next.told() shouldBe told(queue)
                        next.stop()
                    }
                    val last = Process(this, first.disk, signedIn = false)
                    last.session(signedIn = true)
                    last.told() shouldBe null
                    last.signOut.discardingUnsentChanges()
                    runCurrent()
                    last.told() shouldBe null
                }
            }
        }

        test("a note that was left when someone signed in goes at the next signed-in start") {
            runTest {
                val disk = Disk().apply { notes.saved.value = SessionNote.EndedUnsentLost }
                Process(this, disk, signedIn = true).told() shouldBe null
                Process(this, disk, signedIn = false).told() shouldBe SessionNote.Ended // the queue is empty now
            }
        }

        test("a signed-out start with no session before it says nothing") {
            runTest { Process(this, Disk(), signedIn = false).told() shouldBe null }
        }

        test("a note that cannot be written says nothing and does not stop the clear") {
            runTest {
                val phone = Process(this, Disk(), signedIn = true)
                phone.queue(Queue.Unanswered)
                phone.disk.notes.writeFails = true
                phone.session(signedIn = false)
                phone.told() shouldBe null
                phone.disk.queue.changes shouldBe emptyList()
            }
        }

        test(
            "the clear closes an open note only after the copy went, keeps an end, and answers false if either failed",
        ) {
            checkAll(Arb.enum<SessionNote>(), Arb.boolean(), Arb.boolean()) { note, clearFails, writeFails ->
                val notes = FakeSessionNoteStore(note).apply { this.writeFails = writeFails }
                val userData = SessionNoteLocalUserData(FakeLocalUserData(clearFails = clearFails), notes)
                userData.clear() shouldBe (!clearFails && !writeFails)
                val closed = note == SessionNote.Open && !clearFails && !writeFails
                notes.saved.value shouldBe note.takeUnless { closed }
            }
        }

        test("a change that is still being written when the session ends counts as unsent") {
            runTest {
                val store = FakeQueuedChangeStore()
                val slow =
                    object : QueuedChangeStore by store {
                        override suspend fun update(change: (List<QueuedChange>) -> List<QueuedChange>): Boolean {
                            delay(5)
                            return store.update(change)
                        }
                    }
                val record = QueuedRecord(slow, backgroundScope)
                val notes = FakeSessionNoteStore(SessionNote.Open)
                record.queued("l", "i", Wanted())
                SessionEnds(notes, { false }, record::unanswered).ended()
                notes.saved.value shouldBe SessionNote.EndedUnsentLost
            }
        }

        test("a sign-in that comes while the end is noted waits for the clear (#405)") {
            runTest {
                val noting = CompletableDeferred<Boolean>()
                val ends = SessionEnds(FakeSessionNoteStore(), noting::await) { false }
                val cleanup = SignedOutCleanup(FakeSessionState(false), FakeLocalUserData(), backgroundScope, ends)
                cleanup.start()
                runCurrent()
                val answer = async { cleanup.cleared() }
                runCurrent()
                answer.isCompleted shouldBe false
                noting.complete(false)
                answer.await() shouldBe true
            }
        }

        test("a clear whose caller is cancelled still closes the note") {
            runTest {
                val notes = FakeSessionNoteStore(SessionNote.Open)
                val clearing = CompletableDeferred<Unit>()
                val copy = FakeLocalUserData().apply { clearGate = clearing }
                val caller = launch { SessionNoteLocalUserData(copy, notes).clear() }
                runCurrent()
                caller.cancel()
                clearing.complete(Unit)
                runCurrent()
                notes.saved.value shouldBe null
            }
        }
    })
