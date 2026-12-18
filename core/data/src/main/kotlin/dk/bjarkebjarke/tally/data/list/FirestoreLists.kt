package dk.bjarkebjarke.tally.data.list

import com.google.android.gms.tasks.Task
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.ListValidation
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListOverview
import dk.bjarkebjarke.tally.domain.list.ListRename
import dk.bjarkebjarke.tally.domain.list.ListSchema
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.domain.list.TallyList
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.tasks.await
import java.time.Instant

/**
 * [Lists] over Firestore (M2-18, M2-21, M2-21.1; PLAN 3.1 Create list, Update list shapes 1, 2 and 4, Delete list).
 * The overview is two snapshot listeners on `lists`: `createdBy == uid` and, while [membership] says the user is in a
 * household, `sharedWith == householdId` (the rules need the query to fix one of them; PLAN 3.1 LIST-01). Timestamps
 * are read with `ServerTimestampBehavior.ESTIMATE`, so a list just written sorts right before the server answers
 * (PLAN 3.2), and each listener reports its snapshot's `hasPendingWrites` to the session (M2.md L19).
 *
 * Create and rename are queued and not awaited: offline they would never answer, and the change shows at once (M2.md
 * L4); a write the rules deny shows as the listener dropping or reverting it. Delete queues its flag the same way, so
 * the list leaves the overview at once, then awaits it and runs [ListDeletePass], which [ListDeleteResume] runs on
 * every flagged list (at each signed-in start from M2-21.2); share and stop sharing await their write (SYNC-03).
 */
class FirestoreLists internal constructor(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val membership: CurrentMembership,
    private val afterStep: suspend (PassStep) -> Unit,
) : Lists {
    constructor(
        session: FirestoreSession,
        auth: FirebaseAuth,
        membership: CurrentMembership,
    ) : this(session, auth, membership, {})

    /** The app's lists: on the default Firebase app's Auth and the session's household doc. */
    constructor(
        session: FirestoreSession,
    ) : this(session, FirebaseAuth.getInstance(), FirestoreCurrentMembership(session))

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun overview(): Flow<List<TallyList>> =
        membership.current().flatMapLatest { user ->
            if (user == null) {
                flowOf(emptyList())
            } else {
                val own = listener(OWN) { it.whereEqualTo(CREATED_BY, user.uid) }
                val shared =
                    user.householdId?.let { hid -> listener(SHARED) { it.whereEqualTo(SHARED_WITH, hid) } }
                        ?: flowOf(emptyList())
                combine(own, shared, ListOverview::visible)
            }
        }

    /** One query's lists; a failed listener (access lost) gives no lists. */
    private fun listener(
        name: String,
        query: (Query) -> Query,
    ): Flow<List<TallyList>> =
        callbackFlow {
            // One key per query: every registration of it reads the same copy, so a later one overwrites what an
            // earlier one left (a detach keeps a pending write seen, L19), and one's close never erases another's.
            val key = name
            val registration =
                query(
                    session.firestore().collection(LISTS),
                ).addSnapshotListener(MetadataChanges.INCLUDE) { snap, error ->
                    if (snap == null || error != null) {
                        session.detachUnsent(key)
                        trySend(emptyList())
                    } else {
                        session.unsent.report(key, snap.metadata.hasPendingWrites())
                        trySend(snap.documents.mapNotNull(ListDocs::toList))
                    }
                }
            awaitClose {
                registration.remove()
                session.detachUnsent(key)
            }
        }

    override suspend fun create(
        kind: ListKind,
        name: String,
    ): ListCreation {
        val uid = auth.currentUser?.uid
        val invalid = ListValidation.listName(name)
        if (invalid != null || uid == null) return invalid?.let { ListCreation.InvalidName(it) } ?: ListCreation.Failed
        val document = session.firestore().collection(LISTS).document()
        val fields =
            mapOf(
                "kind" to kind.name,
                "name" to ListValidation.normalizedListName(name),
                CREATED_BY to uid,
                SHARED_WITH to null,
                "schemaVersion" to ListSchema.KNOWN_VERSION,
                "createdAt" to FieldValue.serverTimestamp(),
                UPDATED_AT to FieldValue.serverTimestamp(),
                "itemCount" to 0,
                "haveCount" to 0,
            )
        document.set(fields)
        return ListCreation.Created(document.id)
    }

    override suspend fun rename(
        listId: String,
        name: String,
    ): ListRename {
        val invalid = ListValidation.listName(name)
        val document = if (invalid == null) auth.currentUser?.let { visible(listId) } else null
        return when {
            invalid != null -> {
                ListRename.InvalidName(invalid)
            }

            document == null -> {
                ListRename.Failed
            }

            else -> {
                val changes =
                    mapOf(
                        "name" to ListValidation.normalizedListName(name),
                        UPDATED_AT to FieldValue.serverTimestamp(),
                    )
                document.update(changes)
                ListRename.Renamed
            }
        }
    }

    override suspend fun share(listId: String): ListSharing = sharing(listId, share = true)

    override suspend fun stopSharing(listId: String): ListSharing = sharing(listId, share = false)

    /**
     * Update list shape 2 (PLAN 3.1): `sharedWith` to the caller's household, or back to null, on their own list as the
     * server holds it, with `updatedAt`; awaited. Offline the server read fails at once (SYNC-03).
     */
    private suspend fun sharing(
        listId: String,
        share: Boolean,
    ): ListSharing {
        val uid = auth.currentUser?.uid ?: return ListSharing.Failed
        return try {
            val read = started { session.list(listId).get(Source.SERVER) }.await()
            val list = ListDocs.toList(read)
            val own = list?.takeIf { it.createdBy == uid && !it.deleting && (it.sharedWith == null) == share }
            val to = if (share) membership.current().first()?.householdId else null
            if (own == null || (to == null && share)) {
                own?.let { ListSharing.NoHousehold } ?: ListSharing.Failed
            } else {
                started {
                    read.reference.update(
                        mapOf(SHARED_WITH to to, UPDATED_AT to FieldValue.serverTimestamp()),
                    )
                }.await()
                ListSharing.Done
            }
        } catch (expected: FirebaseFirestoreException) {
            ListSharing.Failed // offline, denied, or the instance a sign-out terminated
        }
    }

    override suspend fun delete(listId: String): ListDeletion {
        val document = auth.currentUser?.let { visible(listId) }
        val flag = document?.let(::flag)
        if (document == null || flag == null) return ListDeletion.Failed
        afterStep(PassStep.FLAG)
        return ListDeletePass(document, afterStep).run { flag.await() }
    }

    override suspend fun finishDeletes(): Map<String, ListDeletion> =
        ListDeleteResume(session, auth, membership, afterStep).run()

    /** Update list shape 4, queued: `deleting` and `updatedAt`; null on the instance a sign-out terminated. */
    private fun flag(document: DocumentReference): Task<*>? =
        try {
            // not a suspend function, so the IllegalStateException is never a CancellationException
            document.update(mapOf(ListDeletePass.DELETING to true, UPDATED_AT to FieldValue.serverTimestamp()))
        } catch (expected: IllegalStateException) {
            null
        }

    /**
     * [listId] when the phone's copy holds it and it is not being deleted (the overview's listeners put every visible
     * list there); null otherwise, also on the instance a sign-out terminated (its calls throw, `started`).
     */
    private suspend fun visible(listId: String): DocumentReference? =
        try {
            val doc = started { session.list(listId).get(Source.CACHE) }.await()
            doc.reference.takeIf { doc.exists() && doc.getBoolean(ListDeletePass.DELETING) != true }
        } catch (expected: FirebaseFirestoreException) {
            null // not in the copy, or the instance was terminated
        }

    private companion object {
        const val LISTS = "lists"
        const val CREATED_BY = "createdBy"
        const val SHARED_WITH = "sharedWith"
        const val UPDATED_AT = "updatedAt"
        const val OWN = "overview.own"
        const val SHARED = "overview.shared"
    }
}

/** A list doc as the overview and the open list read it (M2-18, M2-19). */
internal object ListDocs {
    fun toList(doc: DocumentSnapshot): TallyList? {
        val kind = doc.getString("kind")?.let { runCatching { ListKind.valueOf(it) }.getOrNull() }
        val name = doc.getString("name")
        return if (kind == null || name == null) {
            null
        } else {
            TallyList(
                id = doc.id,
                kind = kind,
                name = name,
                createdBy = doc.getString("createdBy"),
                sharedWith = doc.getString("sharedWith"),
                createdAt = instant(doc, "createdAt"),
                updatedAt = instant(doc, "updatedAt"),
                itemCount = doc.getLong("itemCount")?.toInt() ?: 0,
                haveCount = doc.getLong("haveCount")?.toInt() ?: 0,
                deleting = doc.getBoolean("deleting") ?: false,
            )
        }
    }

    fun instant(
        doc: DocumentSnapshot,
        field: String,
    ): Instant =
        (doc.getTimestamp(field, ESTIMATE) ?: Timestamp.now()).let {
            Instant.ofEpochSecond(it.seconds, it.nanoseconds.toLong())
        } // toDate() drops the microseconds an Undo restores (OQ-37)
}
