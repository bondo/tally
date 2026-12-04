package dk.bjarkebjarke.tally.data.household

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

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

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun current(): Flow<CurrentUser?> = users().flatMapLatest(::userOrNull)

    private fun userOrNull(uid: String?): Flow<CurrentUser?> = uid?.let(::user) ?: flowOf(null)

    private fun users(): Flow<String?> =
        callbackFlow {
            val listener = FirebaseAuth.AuthStateListener { trySend(it.currentUser?.uid) }
            auth.addAuthStateListener(listener)
            awaitClose { auth.removeAuthStateListener(listener) }
        }.conflate()

    private fun user(uid: String): Flow<CurrentUser?> =
        document(uid)
            .filterNot { !it.exists() && it.metadata.isFromCache } // nothing cached yet: wait for the server
            .map<DocumentSnapshot, CurrentUser?> { CurrentUser(uid, it.getString(HOUSEHOLD_ID)) }
            .catch { error -> if (error is FirebaseFirestoreException) emit(null) else throw error }

    /** The doc's latest snapshot; a registration on the instance a sign-out terminated ends the flow with an error. */
    private fun document(uid: String): Flow<DocumentSnapshot> =
        callbackFlow {
            val listener =
                EventListener<DocumentSnapshot> { snapshot, error ->
                    if (error != null) {
                        close(error)
                    } else if (snapshot != null) {
                        trySend(snapshot)
                    }
                }
            val registration: ListenerRegistration? =
                try {
                    session.firestore().document("users/$uid").addSnapshotListener(listener)
                } catch (expected: IllegalStateException) {
                    null
                }
            if (registration == null) {
                close(FirebaseFirestoreException("not listening", FirebaseFirestoreException.Code.ABORTED))
            }
            awaitClose { registration?.remove() }
        }.conflate()
}
