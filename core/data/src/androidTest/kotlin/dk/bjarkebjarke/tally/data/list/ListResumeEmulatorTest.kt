package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.SecondPhone
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-21.1 LIST-04.1

/**
 * M2-21.1 on the emulators (`ui` job) with the project's rules: the resume of PLAN 3.1 Delete list at an app start
 * ([FirestoreLists.finishDeletes]), finishers that overlap on two phones ([SecondPhone]), a member's delete and the
 * denied steps of a pass whose list another finisher deleted. [steps] records phone 1's [PassStep]s and [steps2] phone
 * 2's; [atStep] and [atStep2] run there. A [ProcessEnd] thrown there ends the process at that point.
 */
@RunWith(AndroidJUnit4::class)
class ListResumeEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val steps = mutableListOf<PassStep>()
    private var atStep: suspend (PassStep) -> Unit = {}
    private val lists by lazy {
        FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) {
            steps += it
            atStep(it)
        }
    }
    private val items by lazy { FirestoreItems(on.session, on.auth) }
    private var phone: SecondPhone? = null
    private val phone2 get() = phone ?: SecondPhone(on).also { phone = it }
    private val steps2 = mutableListOf<PassStep>()
    private var atStep2: suspend (PassStep) -> Unit = {}
    private val lists2 by lazy {
        FirestoreLists(phone2.session, phone2.auth, FirestoreCurrentMembership(phone2.session, phone2.auth)) {
            steps2 += it
            atStep2(it)
        }
    }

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
        if (home != null) assertEquals(ListSharing.Done, lists.share(id))
        db.waitForPendingWrites().await()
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
            var resume2: Deferred<Map<String, ListDeletion>>? = null
            atStep = {
                if (it == PassStep.FLAG) {
                    db.waitForPendingWrites().await() // the flag on the server, so Bob's start finds the list
                    resume2 = async { lists2.finishDeletes() }
                    withTimeout(WAIT_MS) { read2.await() } // Bob's page read before Ann's pass deletes anything
                }
            }
            assertEquals(ListDeletion.Deleted, lists.delete(id))
            done1.complete(Unit)
            assertEquals(mapOf(id to ListDeletion.Deleted), withTimeout(WAIT_MS) { checkNotNull(resume2).await() })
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
            assertEquals(mapOf(first to ListDeletion.Deleted), withTimeout(WAIT_MS) { resume.await() })
            assertEquals(listOf(PassStep.READ, PassStep.PAGE, PassStep.PAGE), steps)
            assertGone(first)

            val second = listWith(7)
            deleteEndingAfter(second, PassStep.PAGE) // 5 items gone, 2 left
            assertEquals(mapOf(second to ListDeletion.Deleted), lists.finishDeletes())
            assertEquals(listOf(PassStep.READ, PassStep.PAGE), steps)
            assertGone(second)
            assertEquals(emptyMap<String, ListDeletion>(), lists.finishDeletes())
        }

    @Test
    fun aMemberFinishesAFlaggedSharedListAtTheirStart() =
        on.emulatorTest {
            val home = homeWithBob()
            val id = listWith(6, home)
            deleteEndingAfter(id, PassStep.FLAG)
            db.waitForPendingWrites().await() // Ann's flag on the server before her phone is cleared
            on.signIn("Bob")
            assertEquals(mapOf(id to ListDeletion.Deleted), lists.finishDeletes())
            assertEquals(listOf(PassStep.READ, PassStep.PAGE, PassStep.PAGE), steps)
            assertGone(id)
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
            assertEquals(mapOf(own to ListDeletion.Deleted), lists.finishDeletes())
            assertGone(own)
            on.signIn("Ann") // the creator finishes the shared one at her next start
            assertEquals(mapOf(shared to ListDeletion.Deleted), lists.finishDeletes())
            assertGone(shared)
        }

    @Test
    fun anAddOnAnotherPhoneAfterTheFlagIsDeniedAndTheDeleteStillFinishes() =
        on.emulatorTest {
            val id = listWith(2)
            phone2.signIn("Ann")
            phone2.session
                .firestore()
                .document("lists/$id")
                .get(Source.SERVER)
                .await() // phone 2's copy has the list, not yet flagged
            deleteEndingAfter(id, PassStep.FLAG)
            db.waitForPendingWrites().await()
            val add = FirestoreItems(phone2.session, phone2.auth).add(id, ItemFields("Late"))
            assertTrue("$add", add is ItemAdd.Added) // queued on phone 2: its copy does not show the flag yet
            phone2.session
                .firestore()
                .waitForPendingWrites()
                .await() // the server refused the batch
            assertEquals(2, itemPaths(id).size)
            assertEquals(mapOf(id to ListDeletion.Deleted), lists.finishDeletes())
            assertGone(id)
        }

    @Test
    fun aMemberNotTheCreatorFlagsAndDeletesASharedList() =
        on.emulatorTest {
            val home = homeWithBob()
            val id = listWith(6, home)
            on.signIn("Bob")
            on.read("lists/$id") // into Bob's copy, as his overview's listener puts it
            assertEquals(ListDeletion.Deleted, lists.delete(id))
            assertEquals(listOf(PassStep.FLAG, PassStep.READ, PassStep.PAGE, PassStep.PAGE), steps)
            assertGone(id)
        }

    @Test
    fun aDeniedListDeleteAfterAnotherFinisherDeletedTheListEndsAsDeleted() =
        on.emulatorTest {
            val id = listWith(5)
            // The one page is deleted, then another finisher deletes the list before this pass's last step.
            atStep = { if (it == PassStep.PAGE) EmulatorRest.commitAsAdmin(deletion("lists/$id")) }
            assertEquals(ListDeletion.Deleted, lists.delete(id))
            assertEquals(listOf(PassStep.FLAG, PassStep.READ, PassStep.PAGE), steps) // the re-read denied: no retry
            atStep = {}
            assertGone(id)
        }

    /** The paths of the items of [listId] on the server, read past the rules (an item needs its list). */
    private suspend fun itemPaths(listId: String): List<String> {
        FirebaseEmulator.loadAllowAllRules()
        try {
            return db
                .collection("lists/$listId/items")
                .get(Source.SERVER)
                .await()
                .map { "lists/$listId/items/${it.id}" }
        } finally {
            FirebaseEmulator.restoreProjectRules()
        }
    }

    /** Neither the list nor any of its items is on the server, read past the rules. */
    private suspend fun assertGone(listId: String) {
        assertTrue(itemPaths(listId).isEmpty())
        FirebaseEmulator.loadAllowAllRules()
        try {
            assertEquals(false, on.read("lists/$listId").exists())
        } finally {
            FirebaseEmulator.restoreProjectRules()
        }
    }

    private fun deletion(path: String) = JSONObject().put("delete", EmulatorRest.document(path))

    /** A process that ends at a [PassStep]. */
    private class ProcessEnd : RuntimeException("the process ends here")

    private companion object {
        const val WAIT_MS = 10_000L
        const val WAIT_OFFLINE_MS = 1_000L
    }
}
