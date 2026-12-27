package dk.bjarkebjarke.tally.domain.session

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * What the phone remembers of the session (M2-374), and nothing of the account. An end is told of on the sign-in screen
 * (AUTH-02.2), with the changes that were not sent when there were any (AUTH-02.3).
 */
enum class SessionNote {
    /** Someone is signed in: still there with nobody signed in, the session was not ended here. */
    Open,
    Ended,
    EndedUnsentLost,
}

/** The one [SessionNote], app-private; null: none. An implementation throws nothing but `CancellationException`. */
interface SessionNoteStore {
    fun note(): Flow<SessionNote?>

    /** Stores [change] of what is stored, in one step; false when it could not be written. */
    suspend fun update(change: (SessionNote?) -> SessionNote?): Boolean
}

/**
 * How the last session ended, if nobody ended it on this phone. [SignedOutCleanup] calls [opened] and [ended]. A
 * sign-out here clears the phone first ([SessionNoteLocalUserData]), so it leaves no [SessionNote.Open]; [deleting]
 * tells of a deletion of the account on this phone, whose marker goes only after that note. Accepted: a session that
 * ends elsewhere while such a deletion is unfinished goes untold. [unsent]: whether a change has no answer yet.
 */
class SessionEnds(
    private val store: SessionNoteStore,
    private val deleting: suspend () -> Boolean,
    private val unsent: suspend () -> Boolean,
) {
    /** What the sign-in screen tells of; null: nothing. */
    fun told(): Flow<SessionNote?> = store.note().map { note -> note.takeUnless { it == SessionNote.Open } }

    /** Someone is signed in: an earlier end is no longer told of. */
    suspend fun opened() {
        store.update { SessionNote.Open }
    }

    /** Nobody is signed in, and the copy on the phone is not cleared yet. */
    suspend fun ended() {
        // Asked first: once a finished deletion has taken its marker away, the note is closed too.
        if (deleting()) return
        val end = if (unsent()) SessionNote.EndedUnsentLost else SessionNote.Ended
        store.update { if (it == SessionNote.Open) end else it }
    }
}

/**
 * The phone's [userData], and the note of an open session, which goes last: [SignOut] then leaves none, while a clear
 * that failed keeps the session open. An end that is told of stays until someone signs in.
 */
class SessionNoteLocalUserData(
    private val userData: LocalUserData,
    private val store: SessionNoteStore,
) : LocalUserData by userData {
    override suspend fun clear(): Boolean =
        withContext(NonCancellable) {
            userData.clear() && store.update { note -> note.takeUnless { it == SessionNote.Open } }
        }
}
