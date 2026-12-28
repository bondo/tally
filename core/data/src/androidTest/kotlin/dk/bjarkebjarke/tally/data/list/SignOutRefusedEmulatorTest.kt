package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.session.FirebaseAuthentication
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemDelete
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListRename
import dk.bjarkebjarke.tally.domain.session.SignOut
import dk.bjarkebjarke.tally.domain.session.SignOutResult
import dk.bjarkebjarke.tally.domain.session.SignOutTiming
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-323 AUTH-03.1 AUTH-03.2
// trace: M2-322
// trace: M2-324 AUTH-03.2

/**
 * M2-323 on the emulators, with the steps of [NewListItemsEmulatorTest]: Ann signs out while a change the server
 * refused is checked or sent again. The refusal is an answer, so Firestore has nothing pending; the sign-out waits for
 * the change all the same, or asks, and what it does not ask about is on the server. That is read as an administrator:
 * the phone's copy and her session are gone by then.
 */
@RunWith(AndroidJUnit4::class)
class SignOutRefusedEmulatorTest {
    private val new = NewListItemsEmulatorTest()
    private val session get() = new.on.session
    private val db get() = session.firestore()
    private val scope = CoroutineScope(SupervisorJob())

    @Before
    fun setUp() = new.setUp()

    @After
    fun tearDown() {
        scope.cancel()
        new.tearDown()
    }

    @Test
    fun aNewListRefusedOnceIsSavedWithItsItemsBeforeTheSignOut() =
        new.offline {
            val slow =
                ListCommits(session, new.on.auth, {}) { db, id ->
                    later(CHECK_MS).onSuccessTask { session.serverList(db, id) }
                }
            val lists = new.listsOver(slow)
            val id = (lists.create(ListKind.PLAIN, LONG) as ListCreation.Created).id
            listOf("Milk", "Eggs", "Bread").forEach { new.add(id, it) }
            assertEquals(ListRename.Renamed, lists.rename(id, "Films"))
            FirebaseEmulator.loadShortListNameRules()
            db.enableNetwork().await()
            assertSignedOut()
            assertServerHas(id, "Bread", "Eggs", "Milk")
        }

    @Test // another phone ticked Milk meanwhile, so the delete counts it wrong
    fun aRefusedDeleteIsSentAgainBeforeTheSignOut() =
        deletedMeanwhileTicked(new.items) { id ->
            db.enableNetwork().await()
            assertSignedOut()
            assertServerHas(id)
        }

    @Test
    fun whileARefusedNewListIsCheckedSignOutAsksAndSignsOutOnceItIsSaved() =
        new.refusedTillReadBack { id, answer ->
            new.refused(id)
            assertAsks()
            // The open list waits on this one: it is over although the check is not.
            assertEquals(true, withTimeout(WAIT_MS) { session.awaitPendingWrites() })
            answer.setResult(Unit)
            assertSignedOut()
            assertServerHas(id, "Milk")
        }

    @Test
    fun whileARefusedDeleteIsCheckedSignOutAsksAndSignsOutOnceItIsSent() =
        asksUntil { done -> CommitSeams({ db, list, id -> done.onSuccessTask { session.serverView(db, list, id) } }) }

    @Test // M2-322: the connection dropped during the first check
    fun whileARefusedDeleteIsCheckedAgainSignOutAsksAndSignsOutOnceItIsSent() =
        asksUntil { done ->
            val checks = mutableListOf(Tasks.forException<Unit>(NewListItemsEmulatorTest.OFFLINE), done)
            CommitSeams({ db, list, id -> checks.removeAt(0).onSuccessTask { session.serverView(db, list, id) } })
        }

    @Test // M2-324: a delete of the whole list
    fun whileARefusedDeleteOfAListIsCheckedSignOutAsksAndSignsOutOnceItIsDeleted() {
        val refused = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        val lists =
            FirestoreLists(session, new.on.auth, FirestoreCurrentMembership(session, new.on.auth)) { step ->
                if (step == PassStep.REFUSED) refused.complete(Unit).also { answer.await() }
            }
        new.offline {
            val id = saved()
            FirebaseEmulator.loadWritesDeniedRules()
            scope.launch { lists.delete(id) }
            db.enableNetwork().await()
            withTimeout(WAIT_MS) { refused.await() }
            FirebaseEmulator.restoreProjectRules()
            assertAsks()
            answer.complete(Unit)
            assertSignedOut()
            assertEquals(false, EmulatorAdminReads.exists("lists/$id"))
        }
    }

    @Test // Firestore had the refusal, the phone's code not yet: nothing is checked so far
    fun aRefusalThePhoneHasNotFollowedYetMakesSignOutAsk() = asksUntil { done -> CommitSeams(gate = { done }) }

    /** Signing out after a refused delete asks until the task that [seams] waits for is done, then signs out. */
    private fun asksUntil(seams: (Task<Unit>) -> CommitSeams) {
        val done = TaskCompletionSource<Unit>()
        deletedMeanwhileTicked(itemsWith(seams(done.task))) { id ->
            db.enableNetwork().await()
            assertAsks()
            done.setResult(Unit)
            assertSignedOut()
            assertServerHas(id)
        }
    }

    // The add of Milk is refused and its tick held; the add sent again lands, and the list is read before the tick is.
    @Test
    fun aHeldTickBeingCheckedMakesSignOutAskAndIsSavedAfter() {
        val checks = List(2) { TaskCompletionSource<Unit>() }
        val asked = Channel<Int>(Channel.UNLIMITED)
        var count = 0
        val readBack: ReadBack = { db, list, item ->
            val at = count++
            asked.trySend(at)
            (checks.getOrNull(at)?.task ?: later(0)).onSuccessTask { session.serverView(db, list, item) }
        }
        val items = itemsWith(CommitSeams(readBack, checkSeconds = LONG_CHECK_SECONDS))
        new.offline {
            val id = saved()
            FirebaseEmulator.loadWritesDeniedRules()
            val milk = (items.add(id, ItemFields("Milk")) as ItemAdd.Added).id
            assertEquals(ItemTick.Queued, items.setHave(id, milk, true))
            db.enableNetwork().await()
            db.waitForPendingWrites().await()
            withTimeout(WAIT_MS) { asked.receive() } // the add's read-back
            delay(CHECK_MS) // the tick's refusal reaches the phone's code: held
            FirebaseEmulator.restoreProjectRules()
            checks.first().setResult(Unit)
            withTimeout(WAIT_MS) { asked.receive() } // the add landed: the give-back's check
            assertAsks()
            checks.last().setResult(Unit)
            assertSignedOut()
            assertServerHas(id, "Milk")
            assertEquals(true, itemsOf(id).single().getJSONObject("have").getBoolean("booleanValue"))
        }
    }

    @Test
    fun signOutAnywayForgetsWhatWasFollowedSoTheNextSessionIsNotAsked() =
        new.refusedTillReadBack { id, _ ->
            new.refused(id)
            assertAsks()
            assertEquals(SignOutResult.SignedOut, signOut().discardingUnsentChanges())
            new.on.signIn("Bob")
            assertSignedOut()
            assertEquals(false, EmulatorAdminReads.exists("lists/$id"))
        }

    /** [block] with a list whose item Milk Ann deleted offline through [items] while another phone ticked it. */
    private fun deletedMeanwhileTicked(
        items: FirestoreItems,
        block: suspend (id: String) -> Unit,
    ) = new.offline {
        val id = saved("Milk")
        val milk = EmulatorAdminReads.ids("lists/$id/items").single()
        assertEquals(ItemDelete.Deleted::class, items.delete(id, milk)::class)
        val ticked = update("lists/$id/items/$milk", "have" to JSONObject().put("booleanValue", true))
        EmulatorRest.commitAsAdmin(ticked, update("lists/$id", "haveCount" to int(1)))
        block(id)
    }

    /** Ann's list Films with the items [names], on the server and in the phone's copy; she is offline then. */
    private suspend fun saved(vararg names: String): String {
        db.enableNetwork().await()
        val id = (new.lists.create(ListKind.PLAIN, "Films") as ListCreation.Created).id
        names.forEach { new.add(id, it) }
        db.waitForPendingWrites().await()
        db.document("lists/$id").get().await()
        db.collection("lists/$id/items").get().await()
        db.disableNetwork().await()
        return id
    }

    private fun itemsWith(seams: CommitSeams) =
        FirestoreItems(session, new.on.auth, { YEAR }, FirestoreFormerMembers(session, new.on.auth), seams) {}

    private fun signOut(timeoutMs: Long = WAIT_MS) =
        SignOut(
            connectivity = { true },
            userData = session,
            authentication = FirebaseAuthentication(new.on.auth),
            credentials = FakeGoogleCredentials(),
            externalScope = scope,
            timing = SignOutTiming(timeoutMs),
        )

    private suspend fun assertAsks() {
        assertEquals(SignOutResult.ConfirmUnsentChanges(unsentChangesSeen = false), signOut(ASK_MS)())
        assertNotNull(new.on.auth.currentUser)
    }

    private suspend fun assertSignedOut() {
        assertEquals(SignOutResult.SignedOut, signOut()())
        assertNull(new.on.auth.currentUser)
    }

    /** The list Films is on the server with the items [names] and their count. */
    private fun assertServerHas(
        id: String,
        vararg names: String,
    ) {
        val list = EmulatorAdminReads.read("lists/$id").optJSONObject("fields")
        assertEquals("Films", list?.getJSONObject("name")?.getString("stringValue"))
        assertEquals("${names.size}", list?.getJSONObject("itemCount")?.getString("integerValue"))
        assertEquals(names.toList(), itemsOf(id).map { it.getJSONObject("name").getString("stringValue") }.sorted())
    }

    private fun itemsOf(id: String) = EmulatorAdminReads.documents("lists/$id/items").map { it.getJSONObject("fields") }

    /** Done after [ms]. */
    private fun later(ms: Long): Task<Unit> {
        val done = TaskCompletionSource<Unit>()
        scope.launch {
            delay(ms)
            done.setResult(Unit)
        }
        return done.task
    }

    private companion object {
        const val YEAR = 2026
        const val CHECK_MS = 300L
        const val ASK_MS = 2_000L
        const val WAIT_MS = 10_000L
        const val LONG_CHECK_SECONDS = 30L // the held check is not given up while sign-out waits
        val LONG = "M".repeat(FirebaseEmulator.SHORT_ITEM_NAME + 1) // a name only the stricter rules deny
    }
}
