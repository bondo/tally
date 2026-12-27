package dk.bjarkebjarke.tally.domain.session

import dk.bjarkebjarke.tally.domain.connectivity.Connectivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Sign out (AUTH-03; OQ-13, decided 2026-11-17; docs/milestones/M1.md, M1-14), in this order:
 * 1. online ([Connectivity]), wait at most [pendingWritesTimeoutMs] for the server to acknowledge every pending write.
 *    A refusal is an answer too, so then wait, within the same time, till each refused change is checked and sent
 *    again or given up (M2-323). Whenever a wait does not complete (offline, timeout or a failed wait), ask first
 *    ([SignOutResult.ConfirmUnsentChanges]): the write queue survives without any listener, so what listeners saw
 *    picks only the wording;
 * 2. and 3. [LocalUserData.clear]: Firestore `terminate`, then `clearPersistence`;
 * 4. [Authentication.signOut], only after step 3 has finished, and never when it failed;
 * 5. [GoogleCredentials.clearCredentialState], as Google asks at every sign-out;
 * 6. the data layer makes a new Firestore instance at the next use (the next sign-in).
 *
 * Steps 2 to 5 run in [externalScope], an application-wide scope with a `SupervisorJob`: once started they finish even
 * when the screen that asked goes away, which signing out itself causes. M1-32 ends account deletion through
 * [discardingUnsentChanges]. The screen disables "Sign out" while one runs (M1-25), and a new Account follows [running]
 * (M2-381.2). One started while another's steps 2 and 3 run would get a failed wait from
 * [LocalUserData.awaitPendingWrites]; one started after step 3 runs the steps again, on a new Firestore instance.
 * [SignedOutCleanup] clears again after step 4, and is what clears when Firebase signs out by itself (M1-89).
 */
class SignOut(
    private val connectivity: Connectivity,
    private val userData: LocalUserData,
    private val authentication: Authentication,
    private val credentials: GoogleCredentials,
    private val externalScope: CoroutineScope,
    private val timing: SignOutTiming = SignOutTiming(),
) {
    @Volatile
    private var latest: Deferred<SignOutResult>? = null

    @Volatile
    private var latestStarted: TimeMark? = null

    /**
     * Steps 2 to 5 while they run, with how they end; null otherwise. A screen made meanwhile follows it (M2-381.2):
     * the one that asked is gone. Step 1 is not in it, as it ends with the screen that asked.
     */
    val running: Deferred<SignOutResult>? get() = latest?.takeUnless { it.isCompleted }

    /** How long ago [running] started. */
    val runningFor: Duration get() = latestStarted?.elapsedNow() ?: Duration.ZERO

    /**
     * "Sign out": steps 1 to 6, or the question when not every change was saved, or given up, in time.
     * [onClearing] is called when step 1 is over with nothing to ask, so that a screen can tell the waits apart.
     */
    suspend operator fun invoke(onClearing: () -> Unit = {}): SignOutResult {
        val allSent =
            connectivity.isOnline() &&
                withTimeoutOrNull(timing.pendingWritesTimeoutMs) {
                    userData.awaitPendingWrites().also { if (it) userData.awaitRefusedChanges() }
                } == true
        if (allSent) {
            onClearing()
            return discardingUnsentChanges()
        }
        return SignOutResult.ConfirmUnsentChanges(userData.unsentChangesSeen())
    }

    /**
     * "Sign out anyway": steps 2 to 6, whatever was not sent yet. Once the Auth user is deleted ([accountDeleted],
     * M1-32), steps 4 and 5 run even when step 3 failed: Firebase signed out already and nothing runs step 5 later.
     */
    suspend fun discardingUnsentChanges(accountDeleted: Boolean = false): SignOutResult {
        latestStarted = timing.timeSource.markNow()
        return externalScope
            .async {
                val cleared = userData.clear()
                if (!cleared && !accountDeleted) return@async SignOutResult.Failed
                authentication.signOut()
                credentials.clearCredentialState()
                if (cleared) SignOutResult.SignedOut else SignOutResult.Failed
            }.also { latest = it }
            .await()
    }

    companion object {
        /** How long sign-out waits, online, for the server to acknowledge the pending writes. */
        const val PENDING_WRITES_TIMEOUT_MS = 5_000L
    }
}

/** [SignOut]'s waiting time and the clock that tells how long one has run; a test sets them. */
data class SignOutTiming(
    val pendingWritesTimeoutMs: Long = SignOut.PENDING_WRITES_TIMEOUT_MS,
    val timeSource: TimeSource = TimeSource.Monotonic,
)

/**
 * The signed-in user's data on this phone: Firestore's offline cache and its write queue (PLAN 3.2), and every other
 * store the app keeps there for the account (M1-101's household-name copy, M1-25's last-opened times). [clear] deletes
 * them all: it is all that runs when Firebase signs out by itself ([SignedOutCleanup]). An implementation throws
 * nothing but `CancellationException`.
 */
interface LocalUserData {
    /** Suspends until the server has acknowledged every write made before the call; false when the wait failed. */
    suspend fun awaitPendingWrites(): Boolean

    /**
     * Suspends until what follows each write's answer is done (M2-323): a change the server refused is checked there,
     * then sent again and answered, or given up. Apart from [awaitPendingWrites], to which a refusal is an answer.
     */
    suspend fun awaitRefusedChanges()

    /** Whether an active listener's latest snapshot had a write not yet sent. Picks the question's wording only. */
    fun unsentChangesSeen(): Boolean

    /**
     * Deletes the cache and the write queue (Firestore terminate, then clearPersistence); false when it could not.
     * Nothing is written to the copy while it runs. [SignOut] calls it, and [SignedOutCleanup] whenever nobody is
     * signed in: also with nothing left to delete, and while another clear runs.
     */
    suspend fun clear(): Boolean
}

/** How a sign-out ended. */
sealed interface SignOutResult {
    /** Signed out: no session, no copy of the user's data and no credential state is left on the phone. */
    data object SignedOut : SignOutResult

    /**
     * Still signed in: some changes may not have reached the server, so ask first (AUTH-03). [unsentChangesSeen] picks
     * the text: wireframe 39 ("Some changes have not been sent yet") when true, wireframe 45 ("may not have been sent")
     * when false. "Sign out anyway" calls [SignOut.discardingUnsentChanges]; "Cancel" calls nothing.
     */
    data class ConfirmUnsentChanges(
        val unsentChangesSeen: Boolean,
    ) : SignOutResult

    /** The copy on the phone could not be deleted, so the user is still signed in and can try again. */
    data object Failed : SignOutResult
}
