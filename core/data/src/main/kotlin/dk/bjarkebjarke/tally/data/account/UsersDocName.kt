package dk.bjarkebjarke.tally.data.account

import com.google.firebase.FirebaseException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.withTimeoutOrNull

/** What the name gate reads from the users doc. */
internal data class UsersDocName(
    val exists: Boolean,
    val named: Boolean,
)

/** How long the name step and a first save of the name wait for an answer about the account. */
internal const val ASK_MS = 3_000L

/** [reload] with [ASK_MS] to answer. It fails when the account is gone, and when there is no connection. */
internal suspend fun askWithinLimit(reload: suspend () -> Unit) {
    try {
        withTimeoutOrNull(ASK_MS) { reload() }
    } catch (expected: FirebaseException) {
        // The account is gone, and Firebase has signed the phone out; or there is no connection.
    }
}

/**
 * Asks Firebase about the signed-in account with [reload], which signs the phone out when it is gone (M2-315.1). False
 * when the phone is not signed in to that user afterwards; true too with no answer.
 */
internal suspend fun FirebaseAuth.stillSignedInAfter(reload: suspend (FirebaseUser) -> Unit): Boolean {
    val user = currentUser ?: return false
    askWithinLimit { reload(user) }
    return currentUser?.uid == user.uid
}

/**
 * Whether the users doc holds a name. With no doc, [stillSignedIn] asks about the account before the answer, and once
 * more [askAgainMs] later unless the doc changes first. A phone the ask signed out gets no answer from it: the signed
 * out user's null follows. A null doc (signed out, a failed listener) asks nothing. The same doc told of again, as for
 * a change of the snapshot's metadata alone (M2-414), asks nothing more.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun Flow<UsersDocName?>.nameSaved(
    askAgainMs: Long,
    stillSignedIn: suspend () -> Boolean,
): Flow<Boolean> =
    distinctUntilChanged()
        .transformLatest { doc ->
            if (doc == null || doc.exists) {
                emit(doc?.named == true)
            } else if (stillSignedIn()) {
                emit(false)
                delay(askAgainMs)
                stillSignedIn()
            }
        }.distinctUntilChanged()
