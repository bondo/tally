package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListRename
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-21 LIST-04.1
// trace: M2-21.1 LIST-04.1

/**
 * M2-21's delete on the emulators (`ui` job) with the project's rules: the flagging client's pass of PLAN 3.1 Delete
 * list (M2.md L4), also offline, and denied steps. [steps] records each [PassStep]; [atStep] runs there (tests).
 */
@RunWith(AndroidJUnit4::class)
class ListDeleteEmulatorTest {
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

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() {
        FirebaseEmulator.restoreProjectRules()
        on.tearDown()
    }

    private val db get() = on.session.firestore()

    /** Where the test was when [on]'s timeout hit (#1009): the last [mark]s, so a hang names its await. */
    private val marks = mutableListOf<String>()
    private var lastMarkAt = System.nanoTime()
    private var slowest = ""

    private fun mark(at: String) {
        val now = System.nanoTime()
        val ms = (now - lastMarkAt) / NANOS_PER_MS
        lastMarkAt = now
        marks += "$at(+${ms}ms)"
        if (ms > SLOW_MS) slowest += "$at took ${ms}ms; "
    }

    private fun emulatorTest(block: suspend CoroutineScope.() -> Unit) =
        on.emulatorTest {
            try {
                block()
            } catch (e: TimeoutCancellationException) {
                throw AssertionError("timed out after marks=$marks steps=$steps", e)
            }
        }

    /** Ann's new list with [count] items, all on the server. */
    private suspend fun listWith(count: Int): String {
        mark("signIn")
        on.signIn("Ann")
        mark("create")
        val id = (lists.create(ListKind.PLAIN, "Films") as ListCreation.Created).id
        mark("add")
        repeat(count) { items.add(id, ItemFields("Film $it")) }
        mark("waitForPendingWrites")
        db.waitForPendingWrites().await()
        mark("listed")
        return id
    }

    /** The paths of the items of [listId] on the server. */
    private suspend fun itemPaths(listId: String) =
        db
            .collection("lists/$listId/items")
            .get(Source.SERVER)
            .await()
            .map { "lists/$listId/items/${it.id}" }

    /** Neither the list nor any of its items is on the server, read past the rules (an item needs its list). */
    private suspend fun assertGone(listId: String) {
        mark("assertGone")
        FirebaseEmulator.loadAllowAllRules()
        mark("allow-all rules loaded")
        try {
            val listExists = on.read("lists/$listId").exists()
            mark("list read")
            val itemsGone = itemPaths(listId).isEmpty()
            mark("items read")
            assertEquals(listOf(false, true), listOf(listExists, itemsGone))
        } finally {
            FirebaseEmulator.restoreProjectRules()
            mark("project rules restored")
        }
    }

    @Test
    fun theFlagThenTheItemsInPagesOfFiveThenTheListAndAnUnknownListIsFailed() =
        emulatorTest {
            val id = listWith(7)
            assertEquals(ListDeletion.Failed, lists.delete("noSuchList0000000000"))
            assertTrue(steps.isEmpty()) // nothing flagged
            assertEquals(ListDeletion.Deleted, lists.delete(id))
            assertEquals(listOf(PassStep.FLAG, PassStep.READ, PassStep.PAGE, PassStep.PAGE), steps)
            assertGone(id)
        }

    @Test
    fun offlineTheFlagIsWrittenAndTheListHiddenAtOnceAndThePassRunsOnceOnline() =
        emulatorTest {
            val id = listWith(3)
            val shown = MutableStateFlow<List<TallyList>?>(null)
            val overview = launch { lists.overview().collect { shown.value = it } }
            try {
                withTimeout(WAIT_MS) { shown.first { it?.any { list -> list.id == id } == true } }
                db.disableNetwork().await()
                val deletion = async { lists.delete(id) }
                withTimeout(WAIT_MS) { shown.first { it?.none { list -> list.id == id } == true } }
                val copy = db.document("lists/$id").get(Source.CACHE).await()
                assertEquals(listOf(true, true), listOf(copy.getBoolean("deleting"), copy.metadata.hasPendingWrites()))
                assertEquals(listOf(PassStep.FLAG), steps) // no server read before the flag is acknowledged
                db.enableNetwork().await()
                assertEquals(ListDeletion.Deleted, withTimeout(WAIT_MS) { deletion.await() })
            } finally {
                overview.cancel()
            }
            assertGone(id)
        }

    @Test
    fun aDeniedFlagOfAListStillReadableAndNotFlaggedIsFailed() =
        emulatorTest {
            val id = listWith(1)
            db.disableNetwork().await() // so the flag reaches the server only after the rules change
            atStep = { FirebaseEmulator.loadWritesDeniedRules().also { db.enableNetwork().await() } }
            assertEquals(ListDeletion.Failed, lists.delete(id))
            assertEquals(listOf(PassStep.FLAG), steps)
            assertEquals(null, on.read("lists/$id").getBoolean("deleting"))
        }

    @Test
    fun onTheInstanceASignOutTerminatedDeleteShareStopSharingAndRenameFailWithoutThrowing() =
        emulatorTest {
            val id = listWith(1)
            db.terminate().await()
            assertEquals(ListDeletion.Failed, lists.delete(id))
            assertEquals(listOf(ListSharing.Failed, ListSharing.Failed), listOf(lists.share(id), lists.stopSharing(id)))
            assertEquals(ListRename.Failed, lists.rename(id, "Books"))
            assertTrue(steps.isEmpty())
        }

    @Test
    fun aSignOutDuringThePassLeavesTheDeleteWithoutThrowing() =
        emulatorTest {
            val id = listWith(6)
            atStep = { if (it == PassStep.READ) check(on.session.clear()) } // pages on the old instance: Left
            assertEquals(ListDeletion.Left, lists.delete(id))
            assertEquals(listOf(PassStep.FLAG, PassStep.READ), steps)
        }

    @Test
    fun aPageDeniedBecauseAnotherFinisherDeletedTheListEndsAsDeletedWithoutARetry() =
        emulatorTest { pageDeniedBecauseAnotherFinisherDeleted() }

    /** The flake of #1009 (a 60 s timeout on unrelated PRs): the same scenario [REPEATS] times in one test. */
    @Test
    fun aPageDeniedByAnotherFinisherOverAndOverNeverHangs() =
        on.emulatorTest(REPEATS * 10_000L) {
            repeat(REPEATS) {
                steps.clear()
                marks.clear()
                mark("round $it")
                try {
                    pageDeniedBecauseAnotherFinisherDeleted()
                } catch (e: TimeoutCancellationException) {
                    throw AssertionError("round $it hung after marks=$marks steps=$steps", e)
                }
                // A step that is only slow (a backoff of seconds) is the same cause as a hang of 60 s.
                assertEquals("round $it: $marks", "", slowest)
            }
        }

    private suspend fun pageDeniedBecauseAnotherFinisherDeleted() {
        val id = listWith(7)
        // Another finisher deleted the items and then the list after this pass read its page.
        atStep = {
            if (it == PassStep.READ) {
                mark("finisher")
                deleteAsAnotherFinisher(id)
                mark("finisher done")
            }
        }
        mark("delete")
        assertEquals(ListDeletion.Deleted, lists.delete(id))
        mark("deleted")
        assertEquals(listOf(PassStep.FLAG, PassStep.READ), steps) // the page was denied, the re-read too
        atStep = {}
        assertGone(id)
    }

    @Test
    fun aDeniedListDeleteAfterAnotherFinisherDeletedTheListEndsAsDeleted() =
        emulatorTest {
            val id = listWith(5) // one page; another finisher deletes the list before this pass's last step (M2-21.1)
            atStep = { if (it == PassStep.PAGE) deleteAsAnotherFinisher(id) }
            assertEquals(ListDeletion.Deleted, lists.delete(id))
            assertEquals(listOf(PassStep.FLAG, PassStep.READ, PassStep.PAGE), steps) // the re-read denied: no retry
            atStep = {}
            assertGone(id)
        }

    @Test
    fun aDeniedPageOfAListStillFlaggedIsReadAgainAndRetriedAtMostThreeTimes() =
        emulatorTest {
            val id = listWith(2)
            atStep = { if (it == PassStep.READ) FirebaseEmulator.loadWritesDeniedRules() }
            assertEquals(ListDeletion.Left, lists.delete(id))
            assertEquals(listOf(PassStep.FLAG) + List(3) { PassStep.READ }, steps)

            FirebaseEmulator.restoreProjectRules()
            val second = listWith(2)
            steps.clear()
            // Denied once while the list is still flagged: read again, then the retry deletes everything.
            atStep = {
                when {
                    it != PassStep.READ -> Unit
                    steps.count { step -> step == PassStep.READ } == 1 -> FirebaseEmulator.loadWritesDeniedRules()
                    else -> FirebaseEmulator.restoreProjectRules()
                }
            }
            assertEquals(ListDeletion.Deleted, lists.delete(second))
            assertEquals(listOf(PassStep.FLAG, PassStep.READ, PassStep.READ, PassStep.PAGE), steps)
            assertGone(second)
        }

    /** The items of [listId] and then the list deleted past the rules, as another finisher's pass would. */
    private suspend fun deleteAsAnotherFinisher(listId: String) =
        EmulatorRest.commitAsAdmin(*(itemPaths(listId) + "lists/$listId").map(::deletion).toTypedArray())

    private fun deletion(path: String) = JSONObject().put("delete", EmulatorRest.document(path))

    private companion object {
        const val WAIT_MS = 10_000L
        const val REPEATS = 40
        const val SLOW_MS = 5_000L
        const val NANOS_PER_MS = 1_000_000L
    }
}
