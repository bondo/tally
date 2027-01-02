package dk.bjarkebjarke.tally.data.household

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.followedWithRoom
import dk.bjarkebjarke.tally.data.session.leftWithRoom
import dk.bjarkebjarke.tally.data.session.notListening
import dk.bjarkebjarke.tally.data.session.reportedSnapshots
import dk.bjarkebjarke.tally.data.session.told
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.job
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong

/**
 * [CurrentMembership] over Firestore (M1-19.3): a snapshot listener on `users/{uid}` of the user Firebase Auth has
 * signed in, on [session]'s instance, as `householdId` (HH-01). Another user's sign-in follows that user's doc; signed
 * out, or when the listener fails (a sign-out terminated the instance, the rules refuse), the flow gives null.
 */
class FirestoreCurrentMembership(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
) : CurrentMembership {
    /** The app's membership (M1-19.3): on the default Firebase app's Auth, the session's. */
    constructor(session: FirestoreSession) : this(session, FirebaseAuth.getInstance())

    // distinct: the users doc also holds what the lists do not depend on (a name, my list ids), and every screen that
    // follows the membership starts its listeners again at a new value (M2.md N11).
    override fun current(): Flow<CurrentUser?> =
        usersDoc(session, auth) { uid, doc -> CurrentUser(uid, doc.stringOrNull(HOUSEHOLD_ID)) }
            .distinctUntilChanged()
}

/** Tells the users doc's registrations apart in [FirestoreSession.unsent]: one that ends leaves the others' reports. */
private val usersDocListeners = AtomicLong()

/**
 * `users/{uid}` of the user [auth] has signed in, on [session]'s instance, as [read] makes it (also a doc that does not
 * exist): another user's sign-in follows that user's doc; null while signed out and once the listener fails (a sign-out
 * terminated the instance, the rules refuse). A doc the cache holds as not existing waits [OFFLINE_FIRST_START_MS] for
 * the server (M1-39.5). On a full phone it is read once from the phone's copy, and listened to once there is room
 * ([followedWithRoom], M2-372.3.1); one that the copy does not know is listened to at once, as the start would show
 * nothing till there is room; one it holds as not existing is told of as that, after the same wait. Shared by
 * [FirestoreCurrentMembership], [dk.bjarkebjarke.tally.data.account.FirestoreNameState] (M1-39.1), the saved name of
 * [dk.bjarkebjarke.tally.data.account.FirestoreProfileRepository] (M1-39.4) and the list ids of
 * [dk.bjarkebjarke.tally.data.list.MyListMarks] (M2-197.1.2, M2-199.1).
 *
 * Each listener reports whether the doc has a write not yet sent, as the list and item listeners do (M2-414): a pin or
 * an archive writes nothing else, and any other queued write of the doc (the saved name) counts the same.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun <T : Any> usersDoc(
    session: FirestoreSession,
    auth: FirebaseAuth,
    read: (uid: String, doc: DocumentSnapshot) -> T,
): Flow<T?> =
    signedInUids(auth).flatMapLatest { uid ->
        if (uid == null) {
            flowOf(null)
        } else {
            val own = { session.firestore().document("users/$uid") }
            val asked = { register: (EventListener<DocumentSnapshot>) -> ListenerRegistration ->
                reregisteredUntilFirst(REREGISTER_MS, ::notListening) {
                    val key = "users/$uid#${usersDocListeners.incrementAndGet()}"
                    session.reportedSnapshots(key, DocumentSnapshot::getMetadata, register = register)
                }
            }
            session
                .followedWithRoom(
                    copy = asked { own().get(Source.CACHE).told(it) },
                    live = asked { own().addSnapshotListener(MetadataChanges.INCLUDE, it).leftWithRoom(session) },
                ).settleCachedAbsence({ !it.exists() && it.metadata.isFromCache }, OFFLINE_FIRST_START_MS)
                .map<DocumentSnapshot, T?> { read(uid, it) }
                .catch { error -> if (error is FirebaseFirestoreException) emit(null) else throw error }
        }
    }

/**
 * The string in [field], or null when it is missing or holds another type: a stored doc of a shape no build wrote must
 * read as a missing field (M2-60), where `getString` throws.
 */
internal fun DocumentSnapshot.stringOrNull(field: String): String? = get(field) as? String

/** As [stringOrNull], for a Boolean. */
internal fun DocumentSnapshot.booleanOrNull(field: String): Boolean? = get(field) as? Boolean

private fun signedInUids(auth: FirebaseAuth): Flow<String?> =
    callbackFlow {
        val listener = FirebaseAuth.AuthStateListener { trySend(it.currentUser?.uid) }
        auth.addAuthStateListener(listener)
        awaitClose { auth.removeAuthStateListener(listener) }
    }.conflate()

/**
 * [this] with a snapshot that [isCachedAbsence] marks (a doc the phone's cache holds as not existing) held back for
 * [afterMs]: a later snapshot (the server's answer) replaces it, and once the wait is over it is emitted
 * (M1-39.5, #609).
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun <S> Flow<S>.settleCachedAbsence(
    isCachedAbsence: (S) -> Boolean,
    afterMs: Long,
): Flow<S> =
    transformLatest { snapshot ->
        if (isCachedAbsence(snapshot)) delay(afterMs)
        emit(snapshot)
    }

/**
 * [source] collected again every [waitMs] until one collection has answered (M2-107.1, #1141): a listener registered
 * on the instance a sign-out is terminating never answers, and the start waits for the name gate's first value, so it
 * showed nothing. A new collection asks the session for its instance again, a new one once the clear has ended.
 *
 * The silent collections stay until one of them answers, and are cancelled then (M2-166): an answer that takes longer
 * than the wait, or is on its way when the wait ends, still arrives. Their number is not capped: Firestore gives a
 * listener on an unreachable server a cached answer, which ends the registering. An error of any collection but the
 * newest is dropped, as is every error of the others once one has answered.
 *
 * A registration that fails before the first value with an error [retryOn] names (the terminated instance refusing it
 * while the clear still runs) is asked again after [waitMs] too. After the first value the collection that gave it goes
 * on as it is, and any other error ends the flow.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun <T> reregisteredUntilFirst(
    waitMs: Long,
    retryOn: (Throwable) -> Boolean = { false },
    source: () -> Flow<T>,
): Flow<T> =
    channelFlow {
        val winner = CompletableDeferred<Job>()
        val attempts = mutableListOf<Job>()
        var registered = 0
        while (!winner.isCompleted) {
            val number = ++registered
            val refused =
                async {
                    collectRegistration(source, winner, { number == registered }, retryOn) { send(it) }
                }
            attempts += refused
            withTimeoutOrNull(waitMs) {
                select {
                    winner.onJoin {}
                    refused.onJoin {}
                }
            }
            if (refused.isCompleted) {
                if (!refused.await()) break // an empty source is not waited for again
                withTimeoutOrNull(waitMs) { winner.join() } // the instance is still being cleared: ask again later
            }
        }
        val answering = if (winner.isCompleted) winner.getCompleted() else null
        attempts.forEach { if (it !== answering) it.cancel() }
    }

/**
 * One registration of [reregisteredUntilFirst]: collects [source], passing its values to [send] when it is the first
 * to answer ([winner]). True when it was refused with an error [retryOn] names. An error is thrown when it is the
 * answering registration's, or, with no answer yet, the newest one's ([isNewest]).
 */
private suspend fun <T> collectRegistration(
    source: () -> Flow<T>,
    winner: CompletableDeferred<Job>,
    isNewest: () -> Boolean,
    retryOn: (Throwable) -> Boolean,
    send: suspend (T) -> Unit,
): Boolean {
    val self = currentCoroutineContext().job

    fun fails(failure: Throwable) = if (winner.isCompleted) winner.answeredBy(self) else isNewest() && !retryOn(failure)
    return try {
        source().collect {
            winner.complete(self) // only the first to answer is it
            if (winner.answeredBy(self)) send(it)
        }
        false
    } catch (failure: IllegalStateException) {
        // A CancellationException is an IllegalStateException too, and it must go on.
        if (failure is CancellationException || fails(failure)) throw failure
        true
    } catch (failure: FirebaseFirestoreException) {
        if (fails(failure)) throw failure
        true
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
private fun CompletableDeferred<Job>.answeredBy(registration: Job) = isCompleted && getCompleted() === registration

/**
 * How long a doc the cache holds as not existing waits for the server: offline with nothing cached the wait ends and
 * the phone goes on with no doc (a new account's first start); a doc that does hold a household is corrected by the
 * server's snapshot once a connection is back, and a write over it is refused by the rules (P5).
 */
internal const val OFFLINE_FIRST_START_MS = 3_000L

/** How long a users doc listener may stay silent before it is registered again (M2-107.1). */
internal const val REREGISTER_MS = 2_000L
