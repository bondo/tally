package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.FreeSpace
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ListChange
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

// trace: M2-128.2.1 SYNC-02.6
// trace: M2-322
// trace: M2-372.3.1

/**
 * When [ListCommits] follows a denial (S1-02 and R1-03 of #1344), on the emulators: only for the user who made the
 * change, on the instance it was queued on, once the read of the list worked, was denied itself or failed each time
 * it was made again (M2-322); and what it notes
 * of a new list refused before it was found there, so that a later rename of it, lost with the list, is told of.
 */
@RunWith(AndroidJUnit4::class)
class ListReadBackEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val db get() = on.session.firestore()
    private val kinds = Channel<DeniedWrite>(Channel.UNLIMITED)
    private val told = CopyOnWriteArrayList<ItemDenial>()

    /** The first read-back's answer, held once it is [asked] for; those after it read the server. */
    private val answer = TaskCompletionSource<TallyList?>()
    private val asked = CompletableDeferred<Unit>()
    private val held = { db: FirebaseFirestore, listId: String ->
        if (asked.complete(Unit)) answer.task else on.session.serverList(db, listId)
    }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    @Test // the user check alone: the instance is still the session's
    fun aReadBackAnsweredAfterASignOutOnTheSameInstanceIsNotFollowed() =
        notFollowed {
            on.auth.signOut()
            answer.setResult(null)
        }

    @Test // the instance check alone: the user is still signed in
    fun aReadBackAnsweredOnAClearedInstanceForTheSameUserIsNotFollowed() =
        notFollowed {
            check(on.session.clear())
            answer.setResult(null)
        }

    @Test // M2-322: the connection dropped while the list was read, and is back
    fun aRenameWhoseReadBackFailsWithoutADenialIsReadBackAgainAndLands() = readBackOffline(held, "Movies", emptyList())

    @Test // M2-372.3.1: the wait for the server starts a listener, on a full phone the only one on the user's own doc
    fun aRenameIsNotReadBackAgainOnAFullPhoneTillThereIsRoom() =
        readBackOffline(held, "Movies", emptyList(), full = true)

    @Test // M2-322: not saved, and not a lost list, of which nothing is known
    fun aRenameWhoseReadBacksAllFailWithoutADenialIsToldOfAsNotSaved() =
        readBackOffline({ _, _ -> answer.task.also { asked.complete(Unit) } }, "Films", listOf(DeniedWrite.Rejected))

    /**
     * Ann's denied rename of Films to Movies, its [readBack] failing: the list is then [named], the rename [lost]. When
     * the phone is [full] by then, nothing more is heard of it until there is room.
     */
    private fun readBackOffline(
        readBack: ListReadBack,
        named: String,
        lost: List<DeniedWrite>,
        full: Boolean = false,
    ) = signedIn { uid ->
        val id = newId()
        val commits = ListCommits(on.session, on.auth, { kinds.trySend(it) }, readBack)
        commits.commit(id, FILMS, uid)
        db.waitForPendingWrites().await()
        deniedAndAsked { commits.commit(id, ListChange("Movies"), uid) }
        if (full) on.sessions.freeSpace = { FreeSpace.LEAST - 1 }
        answer.setException(FirebaseFirestoreException("offline", Code.UNAVAILABLE))
        if (full) assertNull(withTimeoutOrNull(QUIET_MS) { kinds.receive() })
        on.sessions.freeSpace = { FreeSpace.LEAST }
        assertEquals(DeniedWrite.Rejected, next()) // and sent again, if it was answered
        db.waitForPendingWrites().await()
        assertNull(withTimeoutOrNull(QUIET_MS) { kinds.receive() })
        assertEquals(named, on.read("lists/$id").getString("name"))
        assertEquals(lost.map { ItemDenial(id, null, it) }, told)
    }

    // The new list landed, its answer was lost and the SDK sent it again: denied, but found by the read-back.
    @Test
    fun aRenameOfANewListFoundByItsReadBackIsToldOfOnceTheListIsDeletedElsewhere() =
        signedIn { uid ->
            val id = newId()
            ListCommits(on.session, on.auth, {}).commit(id, FILMS, uid) // the send whose answer was lost
            db.waitForPendingWrites().await()
            val commits = ListCommits(on.session, on.auth, { kinds.trySend(it) })
            commits.commit(id, FILMS, uid)
            assertEquals(DeniedWrite.Benign, next())
            assertARenameIsToldOfOnceDeleted(commits, id, uid)
        }

    // The new list is refused once and lands on its second send, the rules allowing it by then.
    @Test
    fun aRenameOfANewListThatLandedOnItsSecondSendIsToldOfOnceTheListIsDeletedElsewhere() =
        signedIn { uid ->
            val id = newId()
            val commits = ListCommits(on.session, on.auth, { kinds.trySend(it) }, held)
            deniedAndAsked { commits.commit(id, FILMS, uid) }
            answer.setResult(null) // not there
            assertEquals(DeniedWrite.Rejected, next()) // and sent again
            val landed = CompletableDeferred<Unit>() // runs after ListCommits' listener, which notes the landing
            db.waitForPendingWrites().addOnCompleteListener { landed.complete(Unit) }
            withTimeout(WAIT_MS) { landed.await() }
            assertEquals("Films", on.read("lists/$id").getString("name"))
            assertARenameIsToldOfOnceDeleted(commits, id, uid)
        }

    // trace: M2-214
    @Test
    fun aNewListOrRenameOnTheInstanceASignOutTerminatedSaysThatItWasNotQueued() =
        signedIn { uid ->
            val commits = ListCommits(on.session, on.auth, { kinds.trySend(it) })
            val id = newId()
            assertEquals(true, commits.commit(id, FILMS, uid))
            db.terminate().await() // the first step of a sign-out's clear()
            assertEquals(false, commits.commit(id, ListChange("Movies"), uid))
            assertEquals(false, commits.commit(newId(), FILMS, uid))
            assertNull(withTimeoutOrNull(QUIET_MS) { kinds.receive() }) // no denial: nothing to classify or tell of
            assertEquals(emptyList<ItemDenial>(), told)
        }

    /** Ann's denied rename, its read-back held till [between] answered it: not sent again, classified nor told of. */
    private fun notFollowed(between: suspend () -> Unit) =
        signedIn { uid ->
            val id = newId()
            val commits = ListCommits(on.session, on.auth, { kinds.trySend(it) }, held)
            commits.commit(id, FILMS, uid)
            db.waitForPendingWrites().await()
            deniedAndAsked { commits.commit(id, ListChange("Movies"), uid) }
            between()
            assertNull(withTimeoutOrNull(QUIET_MS) { kinds.receive() })
            assertEquals(emptyList<ItemDenial>(), told)
        }

    /** The list [id], known to be there, deleted elsewhere: its rename through [commits] is lost and told of once. */
    private suspend fun assertARenameIsToldOfOnceDeleted(
        commits: ListCommits,
        id: String,
        uid: String,
    ) {
        db.disableNetwork().await()
        commits.commit(id, ListChange("Movies"), uid)
        val delete = JSONObject().put("delete", EmulatorRest.document("lists/$id"))
        EmulatorRest.commitAsAdmin(delete, idempotent = true)
        db.enableNetwork().await()
        assertEquals(DeniedWrite.AccessLost, next())
        assertEquals(listOf(ItemDenial(id, null, DeniedWrite.AccessLost)), told)
    }

    /** [write] denied by rules that deny every write, till its read-back is asked for; the project's rules are back. */
    private suspend fun deniedAndAsked(write: () -> Unit) {
        FirebaseEmulator.loadWritesDeniedRules()
        try {
            write()
            withTimeout(WAIT_MS) { asked.await() }
        } finally {
            FirebaseEmulator.restoreProjectRules()
        }
    }

    /**
     * [block] with Ann signed in and what is told of collected into [told], before the denial is classified: on
     * [dispatcher], Unconfined for the reason of `collectToldOf` in [CountedRacesEmulatorTest] (#928).
     */
    private fun signedIn(
        dispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
        block: suspend (uid: String) -> Unit,
    ) = on.emulatorTest {
        val uid = on.signIn("Ann")
        val telling = launch(dispatcher, CoroutineStart.UNDISPATCHED) { on.session.told.collect { told += it } }
        block(uid) // a failure cancels the collector too
        telling.cancel()
    }

    private fun newId() = db.collection("lists").document().id

    private suspend fun next() = withTimeout(WAIT_MS) { kinds.receive() }

    private companion object {
        const val WAIT_MS = 10_000L
        const val QUIET_MS = 3_000L
        val FILMS = ListChange("Films", ListKind.PLAIN)
    }
}
