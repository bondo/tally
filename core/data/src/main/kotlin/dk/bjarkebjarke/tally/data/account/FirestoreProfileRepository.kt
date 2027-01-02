package dk.bjarkebjarke.tally.data.account

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.HOUSEHOLD_ID
import dk.bjarkebjarke.tally.data.household.memberPath
import dk.bjarkebjarke.tally.data.household.serverTransaction
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.household.stringOrNull
import dk.bjarkebjarke.tally.data.household.usersDoc
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.change
import dk.bjarkebjarke.tally.data.shape.UserPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.account.NameSaving
import dk.bjarkebjarke.tally.domain.account.ProfileRepository
import dk.bjarkebjarke.tally.domain.account.Renaming
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/**
 * [ProfileRepository] over Firestore (M1-39.1, M1-39.3): `users/{uid}.name` (P9) of the user Firebase Auth has signed
 * in, on [session]'s instance. [saveName] reads the doc from the phone's cache only and queues one set it never waits
 * for (a new doc first asks about the account, with a time limit), so it returns offline too and never throws (the
 * interface's rule, R2-01 of M1-136); a write the rules refuse is undone on the phone and leaves the name step in
 * place. [rename] needs a connection and waits for the server. [savedName] follows the doc (M1-39.4).
 */
class FirestoreProfileRepository(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
) : ProfileRepository {
    /** The app's profile (M1-39.1): on the default Firebase app's Auth, the session's. */
    constructor(session: FirestoreSession) : this(session, FirebaseAuth.getInstance())

    /**
     * A doc the cache knows gets the name merged in, so its `householdId` stays. Otherwise the doc is new (create
     * account, the first Google sign-in) and gets `householdId` null with the name, which the rules allow as a create
     * and refuse over a doc that holds a live household (P5). That path is for a doc with no household only: the
     * phone shows `householdId` null until the refusal comes back, and a stale one (the member doc gone) would be
     * cleared before the self-heal raises its notice. The name step (M1-39.2) meets neither while the doc
     * is cached. After an offline first start with nothing cached (M1-39.5) the gate shows it over a doc the phone does
     * not know: one that holds a household refuses the write and the typed name is lost, and a stale `householdId` is
     * cleared before the self-heal raises its notice.
     *
     * A new doc can be one for an account deleted on another phone while this one showed the name step, and the rules
     * take the write for as long as the token lives. So Firebase is asked about the account first, and nothing is
     * written for one that is gone (M2-315.1). Still open: a save between the deletion's two steps, and one made with
     * no connection.
     *
     * With too little free space nothing is read or written, as that could end the app (M2-372.1.1). The answer says
     * so, as the denials that tell of a list's change do not show on the name step.
     */
    override suspend fun saveName(name: String): NameSaving =
        session.change(auth.currentUser?.uid, NameSaving.Failed, NameSaving.NoRoom) { saveNameAs(it, name) }

    private suspend fun saveNameAs(
        uid: String,
        name: String,
    ): NameSaving {
        val doc = doc(uid) ?: return NameSaving.Failed
        val fields =
            when {
                cached(doc) -> UserPayloads.userName(name)
                auth.stillSignedInAfter { it.reload().await() } -> UserPayloads.newUser(name)
                else -> null
            }
        return if (fields == null) {
            NameSaving.Failed
        } else {
            // looked at once more, as the account can have taken seconds to answer
            session.change(uid, NameSaving.Failed, NameSaving.NoRoom) {
                // queued locally; the server's answer is not awaited
                started { doc.set(fields.toFirestore(), SetOptions.merge()) }
                NameSaving.Queued
            }
        }
    }

    /** `users/{[uid]}`; null on a terminated instance: a sign-out is under way, nothing to save for. */
    private fun doc(uid: String): DocumentReference? =
        try {
            session.firestore().document("$USERS/$uid")
        } catch (expected: IllegalStateException) {
            null
        }

    /**
     * Asks the server, with [ASK_MS] to answer: a cache that was cleared at sign-in would know of no name. Not on a
     * full phone, as its answer is written there too (M2-372.1.1).
     */
    override suspend fun saveNameIfNone(name: String) {
        session.change(auth.currentUser?.uid, Unit, Unit) { if (serverSaysNoName(it)) saveName(name) }
    }

    private suspend fun serverSaysNoName(uid: String): Boolean =
        try {
            val read =
                withTimeoutOrNull(ASK_MS) {
                    started { session.firestore().document("$USERS/$uid").get(Source.SERVER) }.await()
                }
            read != null && read.stringOrNull(NAME).isNullOrEmpty()
        } catch (expected: FirebaseFirestoreException) {
            false // no answer, or a terminated instance: a sign-out is under way
        }

    /**
     * One transaction over [ProfileRepository.rename]'s two docs, read in it (a join of the same user, on another
     * phone, that commits between the read and the write makes it run again, M1-39.5, #604): the users doc, and the own
     * member doc in its household (the own path, readable in any household). A stale `householdId` (the caller was
     * removed; the self-heal settles it) has no member doc, so only the name is set; under a tombstone whose cleanup
     * has not reached the member doc the rules refuse the batch whole. Offline, signed out, a users doc that is gone or
     * a terminated instance (a sign-out under way) fails with nothing queued. A full phone does not ask the server
     * (M2-372.1.2.1).
     */
    override suspend fun rename(name: String): Renaming =
        session.change(auth.currentUser?.uid, Renaming.Failed, Renaming.NoRoom) { renameAs(it, name) }

    private suspend fun renameAs(
        uid: String,
        name: String,
    ): Renaming {
        val db = session.firestore()
        return try {
            serverTransaction(db, uid) { tx ->
                val user = tx.get(db.document("$USERS/$uid"))
                val member = user.stringOrNull(HOUSEHOLD_ID)?.let { tx.get(db.document(memberPath(it, uid))) }
                tx.update(user.reference, UserPayloads.userName(name).toFirestore())
                member?.takeIf { it.exists() }?.let {
                    tx.update(
                        it.reference,
                        UserPayloads.memberName(name).toFirestore(),
                    )
                }
            }
            Renaming.Renamed
        } catch (expected: FirebaseFirestoreException) {
            Renaming.Failed // a failed Firestore task fails with this type, `started`'s terminated instance too
        }
    }

    /** The name gate's listener (`usersDoc`) on the users doc, as its name; a doc with no name gives null. */
    override fun savedName(): Flow<String?> =
        usersDoc(session, auth) { _, doc -> doc.stringOrNull(NAME).orEmpty() }
            .map { it?.ifEmpty { null } }
            .distinctUntilChanged()

    /**
     * Whether the phone's cache holds the doc. A doc it does not know, a terminated instance (a sign-out's clear) and
     * a read that hangs on one count as not cached.
     */
    private suspend fun cached(doc: DocumentReference): Boolean =
        try {
            withTimeoutOrNull(CACHE_READ_MS) { started { doc.get(Source.CACHE) }.await().exists() } ?: false
        } catch (expected: FirebaseFirestoreException) {
            false // a failed Firestore task fails with this type: an unknown doc, or `started`'s terminated instance
        }

    private companion object {
        const val USERS = "users"

        /** A cache read takes milliseconds; one on an instance terminated meanwhile never answers. */
        const val CACHE_READ_MS = 2_000L
    }
}

/** The users doc's name field (P9). */
internal const val NAME = "name"
