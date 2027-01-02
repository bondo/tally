package dk.bjarkebjarke.tally.data.list

import android.os.SystemClock
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenSource
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.hasRoom
import dk.bjarkebjarke.tally.data.session.listening
import dk.bjarkebjarke.tally.data.session.reportedSnapshots
import dk.bjarkebjarke.tally.domain.ListValidation
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.list.FinishedDeletes
import dk.bjarkebjarke.tally.domain.list.ListChange
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import dk.bjarkebjarke.tally.domain.list.ListDenial
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListRename
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.domain.list.ListsOverview
import dk.bjarkebjarke.tally.domain.list.OverviewReads
import dk.bjarkebjarke.tally.domain.list.QueryRead
import dk.bjarkebjarke.tally.domain.list.TallyList
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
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
 * L4); [ListCommits] follows one the rules deny. A rename and a delete of a new list the server refused go by what is
 * kept of it while the phone's copy has none (M2-128.4.2.2.3, [plannedList]). Delete queues its flag the same way, so
 * the list leaves the overview at once, then awaits it and runs [ListDeletePass] ([ListDelete], which also follows a
 * refused flag), which [ListDeleteResume] runs on every flagged list (at each signed-in start from M2-21.2). The flag
 * of a shared list is not queued ([SharedListFlag], M2-330.1); nor are share and stop sharing (SYNC-03, M2-333).
 */
class FirestoreLists internal constructor(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val membership: CurrentMembership,
    // the tests' seam; numbers this phone's changes: one instance per app
    private val commits: ListCommits = ListCommits(session, auth, {}),
    // the phone's clock, which also runs while it sleeps: how long a share's read took ([SharingChange])
    private val now: () -> Long = SystemClock::elapsedRealtime,
    private val afterStep: suspend (PassStep) -> Unit,
) : Lists {
    constructor(
        session: FirestoreSession,
        auth: FirebaseAuth,
        membership: CurrentMembership,
    ) : this(session, auth, membership, afterStep = {})

    /** The app's lists: on the default Firebase app's Auth and the session's household doc. */
    constructor(
        session: FirestoreSession,
    ) : this(session, FirebaseAuth.getInstance(), FirestoreCurrentMembership(session))

    private val reads = OverviewReads()

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun overview(): Flow<ListsOverview?> =
        membership.current().flatMapLatest { user ->
            if (user == null) {
                flowOf(ListsOverview(emptyList()))
            } else {
                val own = listener(OWN, "$OWN/${user.uid}") { it.whereEqualTo(CREATED_BY, user.uid) }
                val shared =
                    user.householdId?.let { hid ->
                        listener(SHARED, "$SHARED/$hid") { it.whereEqualTo(SHARED_WITH, hid) }
                    } ?: flowOf(null)
                combine(own, shared, session.deletes) { mine, theirs, deletes ->
                    reads.overview(mine.without(deletes), theirs?.without(deletes))
                }
            }
        }

    /** This read without the lists being deleted here, which a refused flag would show for a moment (M2-324). */
    private fun QueryRead.without(deletes: Set<String>) = copy(lists = lists?.filterNot { it.id in deletes })

    /**
     * One query's reads; a failed one (access lost, a server error, or a sign-out terminated the instance) has no
     * lists, and the listener then says no more. [key] is one per query: every registration of it reads the same copy,
     * so a later one overwrites what an earlier one left (a detach keeps a pending write seen, L19), and one's close
     * never erases another's. [read] names the query of this user or household, for its mark.
     */
    private fun listener(
        key: String,
        read: String,
        query: (Query) -> Query,
    ): Flow<QueryRead> {
        val lists = { query(session.firestore().collection(LISTS)) }
        return session
            .listening(
                { lists().get(Source.CACHE) },
                { session.reportedSnapshots(key, QuerySnapshot::getMetadata, register = it) },
            ) { lists().addSnapshotListener(MetadataChanges.INCLUDE, it) }
            .map { QueryRead(read, it.documents.mapNotNull(ListDocs::toList), !it.metadata.isFromCache) }
            .catch { error ->
                if (error !is FirebaseFirestoreException) throw error
                emit(QueryRead(read, null, fromServer = false))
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
        val change = ListChange(ListValidation.normalizedListName(name), kind)
        return when {
            !session.hasRoom(document.id, null) -> ListCreation.NoRoom
            commits.commit(document.id, change, uid) -> ListCreation.Created(document.id)
            else -> ListCreation.Failed
        }
    }

    override suspend fun rename(
        listId: String,
        name: String,
    ): ListRename {
        val invalid = ListValidation.listName(name)
        val uid = auth.currentUser?.uid
        val on = if (invalid == null && uid != null) session.plannedList(listId) else null
        return when {
            invalid != null -> {
                ListRename.InvalidName(invalid)
            }

            on?.list?.editable == false -> {
                ListRename.ReadOnly // M2-80: nothing queued
            }

            on == null || uid == null -> {
                ListRename.Failed
            }

            !session.hasRoom(listId, null) -> {
                ListRename.NoRoom
            }

            else -> {
                val change = ListChange(ListValidation.normalizedListName(name))
                val queued = commits.commit(listId, change, uid, on.doc?.let(ListDocs::written))
                if (queued) ListRename.Renamed else ListRename.Failed
            }
        }
    }

    override suspend fun share(listId: String): ListSharing = session.awaitedAtSignOut { sharing(listId, share = true) }

    override suspend fun stopSharing(listId: String): ListSharing =
        session.awaitedAtSignOut { sharing(listId, share = false) }

    /**
     * Update list shape 2 (PLAN 3.1): `sharedWith` to the caller's household, or back to null, on their own list as the
     * server holds it, with `updatedAt`; a share of a list with a history also sends `historyFrom` and
     * `historyPrivate` (PLAN 3.1 History: share the list; shape 7 of the rules, M3-12). Never queued
     * ([SharingChange], M2-333), so a sign-out waits for it here. The free space is looked at first (M2-372.1), as the
     * read writes to the phone's copy too.
     * Offline the server read fails at once (SYNC-03), also while the connection returns and its listen is sent: a
     * listener of its own waits for that answer (M2-176.1).
     */
    private suspend fun sharing(
        listId: String,
        share: Boolean,
    ): ListSharing {
        val uid = auth.currentUser?.uid
        return when {
            uid == null -> ListSharing.Failed
            !session.hasRoom(listId, null) -> ListSharing.NoRoom
            else -> sharing(uid, listId, share)
        }
    }

    private suspend fun sharing(
        uid: String,
        listId: String,
        share: Boolean,
    ): ListSharing =
        try {
            val read =
                started {
                    val doc = session.list(listId)
                    session.unanswered
                        .register(listKey(listId), { it.metadata.isFromCache }, { _, _ -> }) {
                            listenTo(doc, ListenSource.DEFAULT, it)
                        }.remove()
                    doc.get(Source.SERVER)
                }.await()
            val list = ListDocs.toList(read)
            if (list != null && ListWrites.readOnly(list, uid)) {
                ListSharing.ReadOnly
            } else {
                SharingChange(session, uid, read, share, now).run(membership).also {
                    if (it == ListSharing.Done) ListWrites.cached(session, uid, listId)
                }
            }
        } catch (expected: FirebaseFirestoreException) {
            ListSharing.Failed // offline, denied, or the instance a sign-out terminated
        }

    override suspend fun delete(listId: String): ListDeletion {
        val user = auth.currentUser
        // R1-01 of #1502: a new list refused here is not in the copy till it is sent again. It may be on the server all
        // the same, or be sent just now, so it is flagged too; the rules deny that where there is none. Read before the
        // copy, as it may be found or land meanwhile.
        val refused = user != null && session.deniedLists.creates.value[listId] == ListDenial.Held
        val on = user?.let { session.plannedList(listId) }
        val document = on?.doc?.reference ?: if (on != null || refused) session.list(listId) else null
        return when {
            on?.list?.editable == false -> {
                ListDeletion.ReadOnly // M2-80: nothing queued
            }

            // with no room, before anything of the list is dropped (M2-372.2)
            user == null || document == null || !session.hasRoom(listId, null) -> {
                ListDeletion.Failed
            }

            else -> {
                val shared = on?.doc?.takeIf { it.getString(SHARED_WITH) != null }
                if (shared == null) commits.deleted(listId)
                val ended = ListDelete(document, user.uid, session, auth, afterStep).run(shared)
                // a shared list can be there still: what was refused of it before is then told of
                if (ended == ListDeletion.Deleted || ended == ListDeletion.Left) commits.deleted(listId)
                ended
            }
        }
    }

    override suspend fun finishDeletes(): FinishedDeletes = ListDeleteResume(session, auth, membership, afterStep).run()

    private companion object {
        const val LISTS = "lists"
        const val CREATED_BY = "createdBy"
        const val SHARED_WITH = "sharedWith"
        const val OWN = "overview.own"
        const val SHARED = "overview.shared"
    }
}

/** A list doc as the overview and the open list read it (M2-18, M2-19). */
internal object ListDocs {
    /** The list's `schemaVersion`; null when it has none, and a non-integer reads as none (M2-80). */
    fun schemaVersion(doc: DocumentSnapshot): Long? = runCatching { doc.getLong("schemaVersion") }.getOrNull()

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
                itemCount = count(doc, "itemCount"),
                haveCount = count(doc, "haveCount"),
                deleting = doc.getBoolean("deleting") ?: false,
                schemaVersion = schemaVersion(doc),
                sort = itemOrder(doc.get("sort")),
                historyFrom =
                    doc.getTimestamp(ListWrites.HISTORY_FROM, ESTIMATE)?.let { instant(doc, ListWrites.HISTORY_FROM) },
            )
        }
    }

    /** The count [field] of [doc], not below 0: the copy may not count an item yet whose removal is queued. */
    private fun count(
        doc: DocumentSnapshot,
        field: String,
    ): Int = (doc.getLong(field) ?: 0L).coerceAtLeast(0L).toInt()

    fun instant(
        doc: DocumentSnapshot,
        field: String,
    ): Instant =
        (doc.getTimestamp(field, ESTIMATE) ?: Timestamp.now()).let {
            Instant.ofEpochSecond(it.seconds, it.nanoseconds.toLong())
        } // toDate() drops the microseconds an Undo restores (OQ-37)

    /** The server's `updatedAt` of [doc]; null while a write of it is unsent, as the copy has only an estimate then. */
    fun written(doc: DocumentSnapshot): Instant? = doc.getTimestamp(UPDATED_AT)?.let { instant(doc, UPDATED_AT) }
}
