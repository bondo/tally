package dk.bjarkebjarke.tally.domain.session

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Deletes the copy on the phone ([LocalUserData.clear]) whenever nobody is signed in (#357, privacy section 2), whoever
 * ended the session. [SignOut] deletes it before it signs out of Firebase, so this clear then finds nothing left; but
 * Firebase also signs out by itself when it cannot refresh the session's token (the account was disabled or deleted,
 * or its password changed on another phone), and without this the copy would stay, shared with the next account that
 * signs in on the phone.
 *
 * A signed-out start clears too: a copy that a stopped process left behind goes before anyone signs in. A clear that
 * fails is tried again at the next signed-out state and before the next sign-in ([cleared], #405): no account signs in
 * on a copy that a failed clear left.
 * One clear at a time; when it ends, only the latest of the states that came meanwhile counts (conflated). Nothing is
 * written to the copy while a clear runs, so a session that came and went needs one more clear at most, and a sign-out
 * that a sign-in followed never reaches the live session's copy. A failing session counts as signed out, as at the
 * start-up root, and ends the watch.
 * M2-374: [ends] notes each session, and its end before the copy goes, for the sign-in screen.
 */
class SignedOutCleanup(
    private val session: SessionState,
    private val userData: LocalUserData,
    private val externalScope: CoroutineScope,
    private val ends: SessionEnds? = null,
) : ClearBeforeSignIn {
    private val started = AtomicBoolean(false)
    private val clearing = Mutex() // one clear at a time, the watcher's or a sign-in's
    private var failed = false // the last clear's answer; read and written under clearing

    /**
     * Watches in [externalScope], an application-wide scope, for the rest of the process. Only the first call starts
     * it: MainActivity calls it at every creation, once its start-up root is ready (M1-89).
     */
    fun start() {
        if (started.compareAndSet(false, true)) externalScope.launch { watch() }
    }

    private suspend fun watch() =
        session
            .signedIn()
            .catch { emit(false) }
            .conflate()
            .collect { signedIn -> if (signedIn) ends?.opened() else clearing.withLock { endAndClear() } }

    private suspend fun endAndClear() {
        ends?.ended()
        clear()
    }

    /**
     * #405: waits for a clear that runs; then true at once while no clear has failed since the last one that worked,
     * else clears now.
     */
    override suspend fun cleared(): Boolean = clearing.withLock { !failed || clear() }

    private suspend fun clear(): Boolean = userData.clear().also { failed = !it }
}

/**
 * What every sign-in asks first (#405): whether the phone holds no copy of a signed-out account's data, because a clear
 * failed after Firebase signed out by itself. False refuses the sign-in: the copy is still there, and the user can try
 * again.
 */
fun interface ClearBeforeSignIn {
    suspend fun cleared(): Boolean
}
