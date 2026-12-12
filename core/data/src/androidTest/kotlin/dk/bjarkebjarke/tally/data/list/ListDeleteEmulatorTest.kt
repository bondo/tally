package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.AggregateSource
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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

// trace: M2-21 LIST-04

/**
 * M2-21's delete against the Auth and Firestore emulators (`ui` job) with the project's rules: the flagging client's
 * pass of PLAN 3.1 Delete list (M2.md L4, #208), the flag, the items in pages of 5 and the list, also offline, and a
 * denied step read again. [steps] counts each [PassStep] and runs [atStep] there, as another finisher or a rules change
 * would come in at that point.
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

    /** Ann's new list with [count] items, all on the server. */
    private suspend fun listWith(count: Int): String {
        on.signIn("Ann")
        val id = (lists.create(ListKind.PLAIN, "Films") as ListCreation.Created).id
        repeat(count) { items.add(id, ItemFields("Film $it")) }
        on.session
            .firestore()
            .waitForPendingWrites()
            .await()
        return id
    }

    /** Neither the list nor any of its items is on the server, read past the rules (an item needs its list). */
    private suspend fun assertGone(listId: String) {
        FirebaseEmulator.loadAllowAllRules()
        try {
            val db = on.session.firestore()
            assertFalse(
                db
                    .document("lists/$listId")
                    .get(Source.SERVER)
                    .await()
                    .exists(),
            )
            val left =
                db
                    .collection("lists/$listId/items")
                    .count()
                    .get(AggregateSource.SERVER)
                    .await()
            assertEquals(0L, left.count)
        } finally {
            FirebaseEmulator.restoreProjectRules()
        }
    }

    @Test
    fun theFlagThenTheItemsInPagesOfFiveThenTheList() =
        on.emulatorTest {
            val id = listWith(7)
            assertEquals(ListDeletion.Deleted, lists.delete(id))
            assertEquals(listOf(PassStep.FLAG, PassStep.READ, PassStep.PAGE, PassStep.PAGE), steps)
            assertGone(id)
        }

    @Test
    fun aListThatIsNotVisibleOrWithNobodySignedInIsFailedAndNothingIsWritten() =
        on.emulatorTest {
            val id = listWith(1)
            assertEquals(ListDeletion.Failed, lists.delete("noSuchList0000000000"))
            on.signIn("Bob")
            assertEquals(ListDeletion.Failed, lists.delete(id)) // Ann's private list
            on.auth.signOut()
            assertEquals(ListDeletion.Failed, lists.delete(id))
            on.signIn("Ann")
            assertEquals(null, on.read("lists/$id").getBoolean("deleting"))
            assertTrue(steps.isEmpty())
        }

    @Test
    fun offlineTheFlagIsWrittenAndTheListHiddenAtOnceAndThePassRunsOnceOnline() =
        on.emulatorTest {
            val id = listWith(3)
            val shown = MutableStateFlow<List<TallyList>?>(null)
            val overview = launch { lists.overview().collect { shown.value = it } }
            try {
                withTimeout(WAIT_MS) { shown.first { it?.any { list -> list.id == id } == true } }
                val db = on.session.firestore()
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
    fun aPageDeniedBecauseAnotherFinisherDeletedTheListEndsAsDeletedWithoutARetry() =
        on.emulatorTest {
            val id = listWith(7)
            // Another finisher deleted the items and then the list after this pass read its page.
            atStep = { if (it == PassStep.READ) deleteAsAnotherFinisher(id) }
            assertEquals(ListDeletion.Deleted, lists.delete(id))
            assertEquals(listOf(PassStep.FLAG, PassStep.READ), steps) // the page was denied, the re-read too
            atStep = {}
            assertGone(id)
        }

    @Test
    fun aDeniedPageOfAListStillFlaggedIsReadAgainAndRetriedAtMostThreeTimes() =
        on.emulatorTest {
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
    private suspend fun deleteAsAnotherFinisher(listId: String) {
        val db = on.session.firestore()
        val paths =
            db
                .collection(
                    "lists/$listId/items",
                ).get(Source.SERVER)
                .await()
                .map { "lists/$listId/items/${it.id}" }
        EmulatorRest.commitAsAdmin(*(paths + "lists/$listId").map(::deletion).toTypedArray())
    }

    private fun deletion(path: String) = JSONObject().put("delete", EmulatorRest.document(path))

    private companion object {
        const val WAIT_MS = 10_000L
    }
}
