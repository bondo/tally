package dk.bjarkebjarke.tally.data.list

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.QuerySnapshot
import dk.bjarkebjarke.tally.data.household.stringOrNull
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.ListsAnswer
import dk.bjarkebjarke.tally.domain.list.ServerListIds
import dk.bjarkebjarke.tally.domain.list.serverListIds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf

/**
 * [ServerListIds] over Firestore (M2-175): once the queued writes are sent, the user's `users/{uid}` doc names the
 * household, then the overview's two queries, all as listeners with metadata changes, so only what the server has
 * confirmed counts; they share the overview's reads while it listens too. A refused listener, or one registered while a
 * sign-out still clears, says nothing more: the next start prunes.
 */
class FirestoreServerListIds(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    /** Sends the queued writes; false when that failed. */
    private val sent: suspend () -> Boolean = session::awaitPendingWrites,
) : ServerListIds {
    /** The app's: on the default Firebase app's Auth, the session's. */
    constructor(session: FirestoreSession) : this(session, FirebaseAuth.getInstance())

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun ids(): Flow<Set<String>> {
        val uid = auth.currentUser?.uid ?: return emptyFlow()
        // A queued write that takes a list out of a query is no pending write of its snapshot: send them all first.
        return flow { if (sent()) emit(Unit) }
            .flatMapLatest { household(uid) }
            .distinctUntilChanged()
            .flatMapLatest { user ->
                if (user == null) {
                    emptyFlow()
                } else {
                    val shared =
                        user.householdId?.let { answers(SHARED_WITH, it) }
                            ?: flowOf(ListsAnswer(emptySet(), fromCache = false, pendingWrites = false))
                    combine(answers(CREATED_BY, uid), shared, ::serverListIds).filterNotNull()
                }
            }
    }

    /** The user doc's household as the server has it; null while the phone only has its own copy. */
    private fun household(uid: String): Flow<Household?> =
        listening { db ->
            db.document("users/$uid").addSnapshotListener(MetadataChanges.INCLUDE) { doc, _ ->
                val confirmed = doc?.takeUnless { it.metadata.isFromCache || it.metadata.hasPendingWrites() }
                trySend(confirmed?.let { Household(it.stringOrNull("householdId")) })
            }
        }

    private fun answers(
        field: String,
        value: String,
    ): Flow<ListsAnswer?> =
        listening { db ->
            val listener = EventListener<QuerySnapshot> { snap, _ -> trySend(snap?.let(::answer)) }
            db.collection("lists").whereEqualTo(field, value).addSnapshotListener(MetadataChanges.INCLUDE, listener)
        }

    private fun answer(snap: QuerySnapshot) =
        ListsAnswer(
            snap.documents.map { it.id }.toSet(),
            snap.metadata.isFromCache,
            snap.metadata.hasPendingWrites(),
        )

    /**
     * What [register]'s listener sends, until it is removed. On the instance a sign-out terminated the registration
     * throws: that says nothing either.
     */
    private fun <T> listening(register: ProducerScope<T?>.(FirebaseFirestore) -> ListenerRegistration): Flow<T?> =
        callbackFlow {
            val registration =
                try {
                    register(session.firestore())
                } catch (expected: IllegalStateException) {
                    null
                }
            awaitClose { registration?.remove() }
        }.conflate()

    private data class Household(
        val householdId: String?,
    )

    private companion object {
        const val CREATED_BY = "createdBy"
        const val SHARED_WITH = "sharedWith"
    }
}
