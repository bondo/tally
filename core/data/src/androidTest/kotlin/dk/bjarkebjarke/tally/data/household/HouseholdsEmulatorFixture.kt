package dk.bjarkebjarke.tally.data.household

import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.TestSessions
import dk.bjarkebjarke.tally.data.endTransactionReads
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.household.HouseholdNameCopy
import dk.bjarkebjarke.tally.domain.household.HouseholdNameStore
import dk.bjarkebjarke.tally.domain.household.HouseholdStart
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.household.OpenInvite
import dk.bjarkebjarke.tally.testing.android.AuthDropReport
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import dk.bjarkebjarke.tally.trace.AndroidSectionTracer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.completeWith
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import java.util.UUID
import java.util.concurrent.Executor

/**
 * The shared fixture of the household emulator tests (#572): the Auth and Firestore emulators with the project's rules,
 * the users (each a Google-style account with a verified email whose `users/{uid}` holds no household and, unless a
 * test says otherwise, a name, AUTH-12), the household stores over them, and the helpers that seed and read back. A
 * user switch starts a new Firestore instance, as the app's sign-out does (M1-14), so no write goes out under the
 * previous user. [HouseholdsEmulatorTest] extends it; the other household emulator test classes hold one.
 */
open class HouseholdsEmulatorFixture {
    internal lateinit var auth: FirebaseAuth
    internal lateinit var session: FirestoreSession

    /** [session] and the other sessions of this test on the shared apps, which [tearDown] retires (M2-391). */
    internal val sessions = TestSessions()
    private val tokens = mutableMapOf<String, String>()
    internal var now = System.currentTimeMillis()
    internal val names = MemoryNameStore()
    internal val households by lazy { FirestoreHouseholds(session, auth, names) { now } }
    internal val details by lazy { FirestoreHouseholdDetails(session, auth, names) { now } }
    internal val start by lazy { FirestoreHouseholdStart(session, auth, names, AndroidSectionTracer) }

    /** The application scope of the self-heal's marker delete (#574), standing in for the app's. */
    internal val appScope = CoroutineScope(SupervisorJob())

    /** Waits for the marker deletes [appScope] still runs: they come after the start's check. */
    internal suspend fun settled() =
        appScope.coroutineContext.job.children
            .toList()
            .joinAll()

    @Before
    fun setUp() {
        endTransactionReads() // what an earlier test left reading, also one that does not use this fixture (M2-405)
        EmulatorRest.requireRunning()
        FirebaseEmulator.restoreProjectRules()
        val app = FirebaseEmulator.app(InstrumentationRegistry.getInstrumentation().targetContext)
        auth = FirebaseAuth.getInstance(app)
        session = sessions.session(app)
    }

    @After
    fun tearDown() {
        if (::session.isInitialized) emulatorTest { sessions.retire() }
        endTransactionReads() // the instances are terminated: nothing answers these reads any more
        if (::auth.isInitialized) auth.signOut()
    }

    /** The codes of [householdId]'s invites, as its signed-in owner lists them (PLAN 3.1 Query invites). */
    internal suspend fun invitesOf(householdId: String) =
        session
            .firestore()
            .collection("invites")
            .whereEqualTo("householdId", householdId)
            .get(Source.SERVER)
            .await()
            .map { it.id }
            .toSet()

    /**
     * Remove member's batch (PLAN 3.1), as the signed-in owner: the marker and the member doc's delete; the marker is
     * left, as by a process that ended before its delete.
     */
    internal suspend fun removeMember(
        householdId: String,
        uid: String,
    ) {
        val db = session.firestore()
        db
            .batch()
            .set(
                db.document("households/$householdId/removed/$uid"),
                mapOf("removedAt" to FieldValue.serverTimestamp()),
            ).delete(db.document("households/$householdId/members/$uid"))
            .commit()
            .await()
    }

    /**
     * Delete household's soft delete (PLAN 3.1), as the signed-in owner: the tombstone, its name cleared and its
     * `createdBy` null (Q1 A).
     */
    internal suspend fun softDelete(householdId: String) {
        session
            .firestore()
            .document("households/$householdId")
            .update("deleted", true, "name", "", "createdBy", null)
            .await()
    }

    /**
     * M2-147: runs [change] once, when the signed-in user's unshare of [listId] (shared now, or by [change] of another
     * call) is written on this phone: after the query that listed it and before its page is sent. The listener runs on
     * Firestore's own queue (a direct executor), which stands still until [change] ends, so [change] uses another phone
     * or [EmulatorRest], never this instance. [change] has [CHANGE_TIMEOUT_MS]: the test's own timeout cannot end a
     * queue that stands still. Await the answer: it throws what [change] threw, and hangs into the test's timeout when
     * nothing was unshared. Only for the owner's unshare in Remove member: the user's own lists are unshared in
     * transactions (M2-156.1), which this listener sees only once they landed. Use [LinkedPhone.asItSends] there.
     */
    internal suspend fun duringTheUnshareOf(
        listId: String,
        change: suspend () -> Unit,
    ): CompletableDeferred<Unit> {
        val listening = CompletableDeferred<Unit>()
        val changed = CompletableDeferred<Unit>()
        var shared = false
        session.firestore().document("lists/$listId").addSnapshotListener(Executor { it.run() }) { list, _ ->
            when {
                list == null || changed.isCompleted -> Unit
                list["sharedWith"] != null -> shared = true
                shared -> changed.completeWith(runCatching { limited(change) })
            }
            listening.complete(Unit)
        }
        listening.await()
        return changed
    }

    private fun limited(change: suspend () -> Unit) = runBlocking { withTimeout(CHANGE_TIMEOUT_MS) { change() } }

    /**
     * M2-173.1: the last step of the start's list delete (`FirestoreLists.finishDeletes`) on the list [id], past the
     * rules, as the hooks that call it cannot use the phone.
     */
    internal fun deleteAsTheResume(id: String) {
        val delete = JSONObject().put("delete", EmulatorRest.document("lists/$id"))
        EmulatorRest.commitAsAdmin(delete, idempotent = true)
    }

    /** The list [id]'s `schemaVersion` set to [value] past the rules (a string fails `listInts` in every update). */
    internal fun schemaVersion(
        id: String,
        value: JSONObject,
    ) {
        val list = JSONObject().put("name", EmulatorRest.document("lists/$id"))
        val update = list.put("fields", JSONObject().put("schemaVersion", value))
        val mask = JSONObject().put("fieldPaths", JSONArray(listOf("schemaVersion")))
        EmulatorRest.commitAsAdmin(JSONObject().put("update", update).put("updateMask", mask))
    }

    /** Signs [name] in; the first time as a new account whose `users/{uid}` holds no household. */
    internal suspend fun signIn(
        name: String,
        nameSaved: Boolean = true,
    ): String {
        check(session.clear())
        val first = name !in tokens
        auth.signInWithCredential(GoogleAuthProvider.getCredential(googleToken(name), null)).await()
        val uid = checkNotNull(auth.currentUser).uid
        if (first) {
            val user = mapOf("householdId" to null) + if (nameSaved) mapOf("name" to name) else emptyMap()
            session
                .firestore()
                .document("users/$uid")
                .set(user)
                .await()
        }
        return uid
    }

    /** [name]'s fake Google ID token, the same at every sign-in (and for the recent sign-in of an account deletion). */
    internal fun googleToken(name: String) =
        tokens.getOrPut(name) { googleIdToken("$name-${UUID.randomUUID()}@example.com") }

    internal fun codes(invites: List<OpenInvite>?) = checkNotNull(invites).map { it.code }.toSet()

    internal fun member(result: Membership) = checkNotNull((result as? Membership.Member)?.householdId) { "$result" }

    internal suspend fun read(path: String) =
        session
            .firestore()
            .document(path)
            .get(Source.SERVER)
            .await()

    internal suspend fun fields(
        path: String,
        vararg keys: String,
    ) = read(path).let { doc -> keys.map { doc[it] } }

    /** Each member's role and name, read as the signed-in member (PLAN 3.1 Reads). */
    internal suspend fun members(householdId: String) =
        session.firestore().collection("households/$householdId/members").get(Source.SERVER).await().associate {
            it.id to listOf(it["role"], it["displayName"])
        }

    /** The Auth emulator takes strict JSON claims as a fake Google ID token; `sub` is the Google account id. */
    private fun googleIdToken(email: String) =
        JSONObject()
            .put("sub", "google-$email")
            .put("email", email)
            .put("email_verified", true)
            .toString()

    /** A hung emulator call fails its test instead of the whole `ui` job; a dropped Auth request says more (#1209). */
    internal fun emulatorTest(
        timeoutMs: Long = TEST_TIMEOUT_MS,
        block: suspend CoroutineScope.() -> Unit,
    ) {
        AuthDropReport.SHARED.around { runBlocking { withTimeout(timeoutMs, block) } }
    }

    /** [start] in a process that ends before the clear (after P6's delete or the cleanup). */
    internal class EndsBeforeTheClear(
        private val start: HouseholdStart,
    ) : HouseholdStart by start {
        override suspend fun clear(uid: String) = false
    }

    /** The app-private store, in memory: one copy for the device, whoever signs in. */
    internal class MemoryNameStore : HouseholdNameStore {
        private var saved: HouseholdNameCopy? = null

        /** Runs once, after the next save. */
        var onSave: (suspend () -> Unit)? = null

        override suspend fun copy() = saved

        override suspend fun save(copy: HouseholdNameCopy) {
            saved = copy
            onSave?.also { onSave = null }?.invoke()
        }

        /** Runs once, before the next delete (a Leave's: after its batch, before its second unshare). */
        var onDelete: (suspend () -> Unit)? = null

        override suspend fun delete(): Boolean {
            onDelete?.also { onDelete = null }?.invoke()
            saved = null
            return true
        }
    }

    private companion object {
        const val TEST_TIMEOUT_MS = 60_000L
        const val CHANGE_TIMEOUT_MS = 15_000L
    }
}
