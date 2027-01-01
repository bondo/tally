package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.SecondPhone
import dk.bjarkebjarke.tally.data.account.FirestoreAccountLists
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.shape.ListPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.account.OwnLists
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.list.FinishedDeletes
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import dk.bjarkebjarke.tally.testing.android.HeldDocument
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart.UNDISPATCHED
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-21.1 LIST-04.1

/**
 * M2-21.1 on the emulators (`ui` job) with the project's rules: the resume of PLAN 3.1 Delete list at an app start
 * ([FirestoreLists.finishDeletes]), finishers that overlap on two phones ([SecondPhone]) and a member's delete.
 * [steps] records phone 1's [PassStep]s and [steps2] phone 2's, or a second pass's on phone 1; [atStep] and [atStep2]
 * run there, and a [ProcessEnd] thrown there ends the process at that point.
 */
@RunWith(AndroidJUnit4::class)
class ListResumeEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val steps = mutableListOf<PassStep>()
    private var atStep: suspend (PassStep) -> Unit = {}
    private val lists by lazy { listsOn(on.session, on.auth, steps) { atStep } }
    private val items by lazy { FirestoreItems(on.session, on.auth) }
    private var phone: SecondPhone? = null
    private val phone2 get() = phone ?: SecondPhone(on).also { phone = it }
    private val steps2 = mutableListOf<PassStep>()
    private var atStep2: suspend (PassStep) -> Unit = {}
    private val lists2 by lazy { listsOn(phone2.session, phone2.auth, steps2) { atStep2 } }

    private fun listsOn(
        session: FirestoreSession,
        auth: FirebaseAuth,
        steps: MutableList<PassStep>,
        at: () -> suspend (PassStep) -> Unit,
    ) = FirestoreLists(session, auth, FirestoreCurrentMembership(session, auth)) { at()(it.also(steps::add)) }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() {
        FirebaseEmulator.restoreProjectRules()
        phone?.tearDown()
        on.tearDown()
    }

    private val db get() = on.session.firestore()

    /** Ann's new list with [count] items, all on the server; shared with Home, which Bob is in, when [home] is set. */
    private suspend fun listWith(
        count: Int,
        home: String? = null,
    ): String {
        on.signIn("Ann")
        val id = (lists.create(ListKind.PLAIN, "Films") as ListCreation.Created).id
        repeat(count) { items.add(id, ItemFields("Film $it")) }
        db.waitForPendingWrites().await() // share reads the list from the server, so the create must be there
        if (home != null) assertEquals(ListSharing.Done, lists.share(id))
        return id
    }

    /** Ann's household Home with Bob in it; Ann is signed in at the end. */
    private suspend fun homeWithBob(): String {
        on.signIn("Ann")
        val home = on.member(on.households.create("Home"))
        val code = checkNotNull(on.households.inviteCode(home))
        on.signIn("Bob")
        on.households.join(code)
        on.signIn("Ann")
        return home
    }

    /** Phone 1's delete of [listId] in a process that ends after its [at] step (the flag sent, or a page). */
    private suspend fun deleteEndingAfter(
        listId: String,
        at: PassStep,
    ) {
        atStep = { if (it == at) throw ProcessEnd() }
        val ended = runCatching { lists.delete(listId) }.exceptionOrNull()
        assertTrue("$ended", ended is ProcessEnd)
        atStep = {}
        steps.clear()
    }

    @Test
    fun twoPhonesFinishOneDeleteAndThePageThatPhone2ReadBeforePhone1DeletedTheListEndsWithoutARetry() =
        on.emulatorTest {
            val home = homeWithBob()
            val id = listWith(7, home)
            phone2.signIn("Bob")
            val read2 = CompletableDeferred<Unit>()
            val done1 = CompletableDeferred<Unit>()
            atStep2 = {
                if (it == PassStep.READ) {
                    read2.complete(Unit)
                    done1.await() // Bob's pages wait until Ann's pass has deleted the list
                }
            }
            var resume2: Deferred<FinishedDeletes>? = null
            atStep = {
                if (it == PassStep.FLAG) {
                    db.waitForPendingWrites().await() // the flag on the server, so Bob's start finds the list
                    resume2 = async { lists2.finishDeletes() }
                    withTimeout(WAIT_MS) { read2.await() } // Bob's page read before Ann's pass deletes anything
                }
            }
            assertEquals(ListDeletion.Deleted, lists.delete(id))
            done1.complete(Unit)
            assertEquals(finished(id), withTimeout(WAIT_MS) { checkNotNull(resume2).await() })
            assertEquals(listOf(PassStep.FLAG, PassStep.READ, PassStep.PAGE, PassStep.PAGE), steps)
            assertEquals(listOf(PassStep.READ), steps2) // its page and the re-read denied: finished, no retry
            assertGone(id)
        }

    @Test
    fun aDeleteWhoseProcessEndedAfterTheFlagOrAfterAPageIsFinishedAtTheNextStart() =
        on.emulatorTest {
            val first = listWith(7)
            db.disableNetwork().await() // the flag stays queued: the start waits for it before any server query
            deleteEndingAfter(first, PassStep.FLAG)
            val resume = async { lists.finishDeletes() }
            delay(WAIT_OFFLINE_MS)
            assertFalse(resume.isCompleted) // still waiting: offline a server query would fail at once
            db.enableNetwork().await()
            assertEquals(finished(first), withTimeout(WAIT_MS) { resume.await() })
            assertEquals(listOf(PassStep.READ, PassStep.PAGE, PassStep.PAGE), steps)
            assertGone(first)

            val second = listWith(7)
            deleteEndingAfter(second, PassStep.PAGE) // 5 items gone, 2 left
            assertEquals(finished(second), lists.finishDeletes())
            assertEquals(listOf(PassStep.READ, PassStep.PAGE), steps)
            assertGone(second)
            assertEquals(finished(), lists.finishDeletes())
        }

    @Test
    fun aMemberFlagsAndDeletesASharedListAndFinishesAnotherFlaggedOneAtTheirStart() =
        on.emulatorTest {
            val home = homeWithBob()
            val kept = listWith(2, home) // shared and not flagged: neither start query may return it (R1-01)
            // Each listWith signs Ann in on a new instance: the flagged list is made last, so her copy still has it.
            val (deleted, flagged) = listWith(6, home) to listWith(6, home)
            deleteEndingAfter(flagged, PassStep.FLAG)
            db.waitForPendingWrites().await() // Ann's flag on the server before her phone is cleared
            on.signIn("Bob")
            val bobs = (lists.create(ListKind.PLAIN, "Bob's") as ListCreation.Created).id // own, not flagged
            on.read("lists/$deleted") // into Bob's copy, as the open list's listeners put it
            db.collection("lists/$deleted/items").get(Source.SERVER).await()
            assertEquals(ListDeletion.Deleted, lists.delete(deleted))
            assertEquals(listOf(PassStep.FLAG, PassStep.READ, PassStep.PAGE, PassStep.PAGE), steps)
            steps.clear()
            assertEquals(finished(flagged), lists.finishDeletes())
            assertEquals(listOf(PassStep.READ, PassStep.PAGE, PassStep.PAGE), steps)
            assertGone(deleted)
            assertGone(flagged)
            assertEquals(listOf(true to 2, true to 0), listOf(onServer(kept), onServer(bobs)))
        }

    @Test
    fun aDeniedSharedQuerySkipsOnlyItselfAndTheOwnFlaggedListsAreFinished() =
        on.emulatorTest {
            val home = homeWithBob()
            val shared = listWith(1, home)
            deleteEndingAfter(shared, PassStep.FLAG)
            db.waitForPendingWrites().await()
            val bob = on.signIn("Bob")
            val own = (lists.create(ListKind.PLAIN, "Bob's") as ListCreation.Created).id
            db.waitForPendingWrites().await()
            deleteEndingAfter(own, PassStep.FLAG)
            db.waitForPendingWrites().await()
            on.signIn("Ann")
            on.removeMember(home, bob) // Bob's users doc still names Home: his shared query is denied
            on.signIn("Bob")
            assertEquals(finished(own), lists.finishDeletes())
            assertGone(own)
            on.signIn("Ann") // the creator finishes the shared one at her next start
            assertEquals(finished(shared), lists.finishDeletes())
            assertGone(shared)
        }

    @Test
    fun anAddOnAnotherPhoneAfterTheFlagIsDeniedAndTheDeleteStillFinishes() =
        on.emulatorTest {
            val id = listWith(2)
            phone2.signIn("Ann")
            val db2 = phone2.session.firestore()
            val copy2 = db2.document("lists/$id").get(Source.SERVER).await()
            // phone 2's copy has the list, not yet flagged; the read also succeeds with "no such list"
            assertTrue("no list on phone 2, from cache: ${copy2.metadata.isFromCache}", copy2.exists())
            deleteEndingAfter(id, PassStep.FLAG)
            db.waitForPendingWrites().await()
            val add = FirestoreItems(phone2.session, phone2.auth).add(id, ItemFields("Late"))
            // queued on phone 2: its copy does not show the flag yet
            if (add !is ItemAdd.Added) fail(addReport(add, phone2.session, phone2.auth, id))
            db2.waitForPendingWrites().await() // the server refused the batch
            assertEquals(true to 2, onServer(id))
            assertEquals(finished(id), lists.finishDeletes())
            assertGone(id)
        }

    @Test
    fun onTheInstanceASignOutTerminatedAndSignedOutTheResumeFindsNothingAndThrowsNothing() =
        on.emulatorTest {
            val id = listWith(1)
            deleteEndingAfter(id, PassStep.FLAG)
            db.waitForPendingWrites().await()
            db.terminate().await() // the first step of a sign-out's clear()
            assertEquals(FinishedDeletes(emptyMap(), answered = false), lists.finishDeletes())
            check(on.session.clear())
            on.auth.signOut()
            assertEquals(FinishedDeletes(emptyMap(), answered = false), lists.finishDeletes())
            assertTrue(steps.isEmpty())
            assertEquals(true to 1, onServer(id)) // left for Ann's next start
        }

    // trace: M2-142
    @Test
    fun aSharedListWhoseFlagIsStillQueuedWhenTheResumeQueriesIsLeftToTheNextStart() =
        on.emulatorTest {
            val home = homeWithBob()
            val id = listWith(2, home)
            on.signIn("Bob")
            on.read("lists/$id") // into Bob's copy, as his overview's listener puts it
            val asked = CompletableDeferred<Unit>()
            val answer = CompletableDeferred<Unit>()
            val real = FirestoreCurrentMembership(on.session, on.auth)
            // The resume has waited for the queued writes and run its own query when it asks for the household.
            val late =
                object : CurrentMembership {
                    override fun current() =
                        flow {
                            asked.complete(Unit)
                            answer.await()
                            emitAll(real.current())
                        }
                }
            val resuming = FirestoreLists(on.session, on.auth, late) {}
            val flag =
                HeldDocument("lists/$id").use {
                    val resume = async { resuming.finishDeletes() }
                    withTimeout(WAIT_MS) { asked.await() }
                    // Queued as an app from before M2-330.1 did, and still there while the document is held
                    val flag = db.document("lists/$id").update(ListPayloads.deleting().toFirestore())
                    answer.complete(Unit) // the shared query now finds the list, flagged by the pending write only
                    // A resume that takes the list would time out here: its pass waits behind the held flag.
                    assertEquals(finished(), withTimeout(WAIT_MS) { resume.await() })
                    flag
                }
            withTimeout(WAIT_MS) { flag.await() }
            assertEquals(finished(id), lists.finishDeletes()) // the next start's
            assertGone(id)
        }

    // trace: M2-173 LIST-04.1
    @Test
    fun aStartOfflineWithNothingQueuedSaysTheServerDidNotAnswerAndTheNextOneFinishesTheLists() =
        on.emulatorTest {
            val home = homeWithBob()
            val shared = listWith(1, home)
            deleteEndingAfter(shared, PassStep.FLAG)
            db.waitForPendingWrites().await() // flagged by Ann, on the server
            val bob = on.signIn("Bob")
            on.read("users/$bob") // cached: offline the resume must not wait for the household
            db.disableNetwork().await()
            val offline = withTimeout(WAIT_MS) { lists.finishDeletes() }
            assertEquals(FinishedDeletes(emptyMap(), answered = false), offline)
            assertTrue(steps.isEmpty())
            db.enableNetwork().await()
            assertEquals(finished(shared), lists.finishDeletes())
            assertGone(shared)
        }

    // trace: M2-173 LIST-04.1
    @Test
    fun aConnectionLostAfterTheOwnQueryIsNotAnsweredAndTheListItFoundIsLeft() =
        on.emulatorTest {
            homeWithBob()
            val own = listWith(1)
            deleteEndingAfter(own, PassStep.FLAG)
            db.waitForPendingWrites().await()
            on.read("users/${on.auth.currentUser?.uid}")
            val real = FirestoreCurrentMembership(on.session, on.auth)
            val dropping =
                object : CurrentMembership {
                    override fun current() =
                        flow {
                            db.disableNetwork().await() // asked for after the own query, before the shared one
                            emitAll(real.current())
                        }
                }
            val resuming = FirestoreLists(on.session, on.auth, dropping) {}
            val dropped = withTimeout(WAIT_MS) { resuming.finishDeletes() }
            assertEquals(FinishedDeletes(mapOf(own to ListDeletion.Left), answered = false), dropped)
            db.enableNetwork().await()
            assertEquals(finished(own), lists.finishDeletes())
            assertGone(own)
        }

    // trace: M2-173 LIST-04.1
    @Test
    fun aStartOfflineInNoHouseholdIsNotAnsweredEitherAndTheNextOneFinishesTheOwnList() =
        on.emulatorTest {
            val own = listWith(1) // Ann is in no household: her own query is the only one
            deleteEndingAfter(own, PassStep.FLAG)
            db.waitForPendingWrites().await()
            on.read("users/${on.auth.currentUser?.uid}") // cached: offline the resume must not wait for the household
            db.disableNetwork().await()
            val offline = withTimeout(WAIT_MS) { lists.finishDeletes() }
            assertEquals(FinishedDeletes(emptyMap(), answered = false), offline)
            db.enableNetwork().await()
            assertEquals(finished(own), lists.finishDeletes())
            assertGone(own)
        }

    // trace: M2-173 LIST-04.1
    @Test
    fun aResumeThatCannotReadTheHouseholdIsNotAnsweredAndStillFinishesTheOwnLists() =
        on.emulatorTest {
            val own = listWith(1)
            deleteEndingAfter(own, PassStep.FLAG)
            val unreadable =
                object : CurrentMembership {
                    override fun current() = flowOf(null) // as FirestoreCurrentMembership once its listener failed
                }
            val resuming = FirestoreLists(on.session, on.auth, unreadable) {}
            val expected = FinishedDeletes(mapOf(own to ListDeletion.Deleted), answered = false)
            assertEquals(expected, resuming.finishDeletes())
            assertGone(own)
        }

    // trace: M3-12.1.1 LIST-04.1
    @Test
    fun aResumeWaitsForTheDeleteOfTheSameListOnThisPhoneAndThenFindsItGone() =
        on.emulatorTest {
            val id = listWith(7)
            val asked = CompletableDeferred<Unit>()
            val real = FirestoreCurrentMembership(on.session, on.auth)
            // The resume has found the list when it asks for the household, and its pass is what comes next.
            val telling =
                object : CurrentMembership {
                    override fun current() = real.current().onStart { asked.complete(Unit) }
                }
            val resuming = FirestoreLists(on.session, on.auth, telling) { steps2 += it }
            var resume: Deferred<FinishedDeletes>? = null
            atStep = {
                if (it == PassStep.READ) {
                    resume = async { resuming.finishDeletes() } // the app comes to the front meanwhile
                    withTimeout(WAIT_MS) { asked.await() }
                    delay(WAIT_OFFLINE_MS)
                    assertEquals(emptyList<PassStep>(), steps2) // it has not read what this pass is about to delete
                }
            }
            assertEquals(ListDeletion.Deleted, lists.delete(id))
            assertEquals(finished(id), withTimeout(WAIT_MS) { checkNotNull(resume).await() })
            assertEquals(listOf(PassStep.FLAG, PassStep.READ, PassStep.PAGE, PassStep.PAGE), steps)
            assertTrue(steps2.isEmpty())
            assertGone(id)
        }

    // trace: M3-12.1.1 LIST-04.1
    @Test
    fun aCancelledDeleteHasItsTurnTillTheServerAnsweredThePageOnItsWay() =
        on.emulatorTest {
            val id = listWith(7)
            val first = EmulatorAdminReads.ids("lists/$id/items").min() // on the first page
            val read = CompletableDeferred<Unit>()
            atStep = { if (it == PassStep.READ) read.complete(Unit) }
            val next =
                HeldDocument("lists/$id/items/$first").use {
                    val delete = launch { lists.delete(id) }
                    withTimeout(WAIT_MS) { read.await() }
                    // its page is sent, and not answered while the item is held
                    withTimeout(WAIT_MS) { delete.cancelAndJoin() }
                    val list = db.document("lists/$id")
                    val session = on.session
                    val uid = checkNotNull(on.auth.currentUser).uid
                    val pass = ListDeletePass(session, list, uid, session.deletePasses, { step -> steps2 += step })
                    val next = async { pass.run {} }
                    delay(WAIT_OFFLINE_MS)
                    assertEquals(emptyList<PassStep>(), steps2)
                    next
                }
            assertEquals(ListDeletion.Deleted, withTimeout(WAIT_MS) { next.await() })
            assertEquals(listOf(PassStep.READ, PassStep.PAGE), steps2) // the two items left
            assertGone(id)
        }

    // trace: M3-12.1.1 LIST-04.1
    @Test
    fun aSharedListsDeleteAndAnAccountDeletionWaitForTheTurnBeforeTheirs() =
        on.emulatorTest {
            val shared = listWith(0, homeWithBob())
            val bob = on.signIn("Bob")
            val own = (lists.create(ListKind.PLAIN, "Bob's") as ListCreation.Created).id
            on.read("lists/$shared") // into Bob's copy
            val turn = CompletableDeferred<Unit>()
            for (id in listOf(shared, own)) launch { on.session.deletePasses.alone(id) { turn.await() } }
            val account = FirestoreAccountLists(on.session, on.auth, { _, _ -> }) { steps2 += it }
            val deletes = mutableListOf(async { lists.delete(shared) == ListDeletion.Deleted })
            deletes += async { account.deleteOwnLists(bob) == OwnLists.Gone }
            withTimeout(WAIT_MS) { while (steps.isEmpty() || steps2.isEmpty()) delay(1) }
            // finds the list flagged by the one before
            deletes += async { account.deleteOwnLists(bob) == OwnLists.Gone }
            delay(2 * WAIT_OFFLINE_MS)
            assertEquals(List(2) { PassStep.FLAG }, steps + steps2) // none has read its list
            turn.complete(Unit)
            assertEquals(List(3) { true }, withTimeout(WAIT_MS) { deletes.awaitAll() })
            for (id in listOf(shared, own)) assertFalse(EmulatorAdminReads.exists("lists/$id"))
        }

    // trace: M3-12.1.1
    @Test
    fun aSignOutLeavesNoTurnForAWaitingPassOrTheNextUsersToWaitFor() =
        on.emulatorTest {
            val passes = on.session.deletePasses
            val unanswered = launch(start = UNDISPATCHED) { passes.alone("films") { awaitCancellation() } }
            val waiting = launch(start = UNDISPATCHED) { passes.alone("films") {} }
            check(on.session.clear())
            withTimeout(WAIT_MS) { on.session.deletePasses.alone("films") { waiting.join() } }
            unanswered.cancel()
        }

    /** A resume the server answered in full that finished exactly [ids]. */
    private fun finished(vararg ids: String) =
        FinishedDeletes(ids.associateWith { ListDeletion.Deleted }, answered = true)

    /** Whether [listId] is on the server, and its items there, read past the rules (an item needs its list). */
    private suspend fun onServer(listId: String): Pair<Boolean, Int> {
        FirebaseEmulator.loadAllowAllRules()
        try {
            return on.read("lists/$listId").exists() to
                db
                    .collection("lists/$listId/items")
                    .get(Source.SERVER)
                    .await()
                    .size()
        } finally {
            FirebaseEmulator.restoreProjectRules()
        }
    }

    private suspend fun assertGone(listId: String) = assertEquals(false to 0, onServer(listId))

    /** A process that ends at a [PassStep]. */
    private class ProcessEnd : RuntimeException("the process ends here")

    private companion object {
        const val WAIT_MS = 10_000L
        const val WAIT_OFFLINE_MS = 1_000L
    }
}
