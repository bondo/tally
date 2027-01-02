package dk.bjarkebjarke.tally.data.session

import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import dk.bjarkebjarke.tally.data.list.DeletePasses
import dk.bjarkebjarke.tally.data.list.FormerMemberPasses
import dk.bjarkebjarke.tally.data.list.HeldChange
import dk.bjarkebjarke.tally.data.list.ListDelete
import dk.bjarkebjarke.tally.data.list.UnansweredListens
import dk.bjarkebjarke.tally.domain.list.DeniedLists
import dk.bjarkebjarke.tally.domain.list.HistoryBudget
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.KeptLists
import dk.bjarkebjarke.tally.domain.list.OpenHistories
import dk.bjarkebjarke.tally.domain.list.QueuedRecord
import dk.bjarkebjarke.tally.domain.list.UnsentChanges
import dk.bjarkebjarke.tally.domain.list.UnsentUpdates
import dk.bjarkebjarke.tally.domain.list.detachUntilSent
import dk.bjarkebjarke.tally.domain.session.LocalUserData
import dk.bjarkebjarke.tally.domain.session.OpenFollowUps
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/**
 * The signed-in user's Firestore instance, one per session, and its copy on the phone (PLAN 3.2; steps 1 to 3 and 6 of
 * the M1-14 sign-out). Repositories ask [firestore] at every use and never keep the instance: [clear] terminates it and
 * deletes its cache and write queue, and the first [firestore] call after that makes a new instance with [newInstance],
 * because a terminated one allows nothing but `clearPersistence`. [newInstance] is the app's only way to an instance:
 * while [clear] runs, [firestore] still answers the terminated one, so nothing opens the files again before they are
 * deleted. `SignOut` calls [awaitPendingWrites], [awaitRefusedChanges] and [clear] in turn; a second sign-out can start
 * while the first one's [clear] still runs, and [awaitPendingWrites] meanwhile answers a failed wait.
 * `SignedOutCleanup` also calls [clear] whenever nobody is signed in (M1-89), also when no screen asked (Firebase
 * signed out by itself), so a repository can get the terminated instance at any time: its Firestore calls then throw
 * `IllegalStateException`, and a `get()` in flight when it is terminated never answers, so a read has a time limit (the
 * update gate's, M1-82) and the gate's read goes once more to the new instance when [holds] says the clear has ended
 * (#407). After `SignOut`'s clear that one works on a new, empty instance; while another runs, on the same one
 * (terminating it again is a no-op). A transaction on the terminated instance is ended too ([endTransactions]).
 */
class FirestoreSession(
    internal val settling: CoroutineScope = CoroutineScope(SupervisorJob()),
    /** The unanswered writes, kept over a restart (M2-213); [clear] forgets them. Null: none are noted. */
    internal val queued: QueuedRecord? = null,
    /**
     * The bytes the app may still use where Firestore keeps its files, read before each change ([hasRoom]), and by the
     * clean-up of former members at its start and before each page (M2-396); for listeners by [roomToListen], and for
     * the household's changes, the rename, the first save of the name and the self-heal's writes (M2-372.1.2,
     * M2-372.1.2.1, M2-372.1.1), and by the passes of a list's delete and the list steps of an account deletion
     * (M2-372.4), and before the reads of a return to the app: the user's own doc, the update gate's and the
     * self-heal's, which Delete account makes too, and the open invites (M2-372.3.1).
     */
    internal val freeSpace: () -> Long = { Long.MAX_VALUE },
    /** The phone's, whoever is signed in (M3-12.1.2): [clear] leaves it as it is. */
    internal val historyBudget: HistoryBudget = HistoryBudget(),
    private val newInstance: () -> FirebaseFirestore,
) : LocalUserData,
    UnsentUpdates {
    /** The app's holder (M1-88): the default Firebase app's Firestore, each instance on [emulator] if any (M2-42). */
    constructor(
        emulator: FirestoreEmulator? = null,
        freeSpace: () -> Long = { Long.MAX_VALUE },
        settling: CoroutineScope = CoroutineScope(SupervisorJob()),
        queued: QueuedRecord? = null,
        historyBudget: HistoryBudget = HistoryBudget(),
    ) : this(
        settling,
        queued,
        freeSpace,
        historyBudget,
        emulator?.let { e -> PointEachNew({ FirebaseFirestore.getInstance() }) { it.useEmulator(e.host, e.port) } }
            ?: { FirebaseFirestore.getInstance() },
    )

    private val lock = Any()
    private var current: FirebaseFirestore? = null

    /** For the data layer only (checklist section 1): nothing outside `:core:data` touches Firestore. */
    internal fun firestore(): FirebaseFirestore = synchronized(lock) { current ?: newInstance().also { current = it } }

    /** Whether [firestore] still answers [instance]: false once a [clear] on it has ended (#407). */
    internal fun holds(instance: FirebaseFirestore): Boolean = synchronized(lock) { current === instance }

    override suspend fun awaitPendingWrites(): Boolean {
        val instance = firestore()
        val wait =
            try {
                instance.waitForPendingWrites()
            } catch (expected: IllegalStateException) {
                // A clear() still running terminated the instance: a second sign-out while the first one finishes.
                // Not around await(): a CancellationException is an IllegalStateException too, and it must go on.
                return false
            }
        return try {
            wait.await()
            true
        } catch (expected: FirebaseFirestoreException) {
            // Firestore fails the wait when the signed-in user changes before the server acknowledged every write.
            false
        }
    }

    private val followUps = OpenFollowUps()

    /** Apart from [awaitPendingWrites], which the open list and others wait on for what Firestore itself has queued. */
    override suspend fun awaitRefusedChanges() = followUps.awaitNone()

    /**
     * [handle] gets the answer of [task]: a write's, or a check's after a refusal. A sign-out waits till it has
     * returned, and so for each step that it follows this way in turn (M2-323); [clear] forgets them all.
     */
    internal fun <T> awaitedAtSignOut(
        task: Task<T>,
        handle: (Task<T>) -> Unit,
    ) {
        val step = followUps.begin()
        task.addOnCompleteListener { done ->
            try {
                handle(done)
            } finally {
                followUps.end(step)
            }
        }
    }

    /** As [awaitedAtSignOut], for a [block] that suspends, from now till it has ended. */
    internal suspend fun <T> awaitedAtSignOut(block: suspend () -> T): T {
        val step = followUps.begin()
        return try {
            block()
        } finally {
            followUps.end(step)
        }
    }

    /** What the list, item and users doc listeners saw (M2.md L19): each snapshot's `hasPendingWrites`. */
    internal val unsent = UnsentChanges()

    /** The open list's server listeners, also those left before an answer (M2-176.1); [clear] forgets them. */
    @Volatile internal var unanswered = UnansweredListens(settling) { it.leftWithRoom(this) }
        private set

    /** What takes former members' uids off the lists opened, also once they are left (M2-385); [clear] ends it. */
    internal val formerMembers = FormerMemberPasses(settling)

    /** The item changes denied behind a new list's denied create (M2-128.4.1); [clear] forgets them. */
    @Volatile internal var deniedLists = DeniedLists<HeldChange>()
        private set

    /**
     * What is kept of a new list the server refused (M2-128.4.2.2.1), till all of it was sent again and an open screen
     * read it so; [clear] forgets it.
     */
    @Volatile internal var keptLists = KeptLists()
        private set

    /**
     * The lists whose delete is still followed ([ListDelete]): the overview leaves them out, also while a refused one
     * is checked, so that nobody changes a list that the second send deletes (R1-01 of #1623); [clear] forgets them.
     */
    internal val deletes = MutableStateFlow<Set<String>>(emptySet())

    /** One pass of a list's delete at a time (M3-12.1.1); [clear] ends every turn, the next instance has its own. */
    @Volatile internal var deletePasses = DeletePasses()
        private set

    /**
     * The lost changes the user is told of (SYNC-02), of every repository on this session (M2-128.3): `Items.denials`.
     * Never suspends nor fails an emit: past [DENIALS] not yet collected, the oldest is dropped.
     */
    internal val told = MutableSharedFlow<ItemDenial>(0, DENIALS, BufferOverflow.DROP_OLDEST)

    /** What the user changed on each open list, for its Undo and Redo (M3-04.4); [clear] forgets it. */
    internal val histories = OpenHistories()

    override fun unsentChangesSeen(): Boolean = unsent.seen

    /** Whether a change is unsent, as it changes: [overdue] dates it for the offline banner (SYNC-01). */
    override fun updates(): Flow<Boolean> = unsent.updates

    /** One for all screens, so that a change of screen does not count the age of an unsent change anew (M2-411). */
    override val changes: Flow<Any> get() = unsent.changes

    override val overdue: Flow<Boolean> by lazy {
        super<UnsentUpdates>.overdue.stateIn(settling, SharingStarted.Lazily, false)
    }

    /** A listener is gone: its pending write counts as unsent until Firestore has sent it (M2-35.1, R1-01). */
    internal fun detachUnsent(listener: String) = unsent.detachUntilSent(listener, settling) { awaitPendingWrites() }

    /**
     * Once started it finishes, also for a cancelled caller, so it never leaves a terminated instance over files it has
     * not deleted. False when the files or the [queued] record could not be cleared.
     */
    override suspend fun clear(): Boolean {
        val instance = firestore()
        return try {
            withContext(NonCancellable) {
                unsent.clear()
                instance.terminate().await()
                instance.endTransactions() // their reads are never answered now, and would keep their threads
                followUps.clear() // a terminated instance may never answer
                deletePasses.clear() // nor may a pass on it
                deletePasses = DeletePasses()
                formerMembers.clear()
                unanswered = UnansweredListens(settling) { it.leftWithRoom(this@FirestoreSession) }
                deniedLists = DeniedLists()
                keptLists = KeptLists()
                deletes.value = emptySet()
                histories.clear()
                instance.clearPersistence().await()
                queued?.clear() ?: true
            }
        } catch (expected: FirebaseFirestoreException) {
            // The files could not be deleted; the next try starts from a new instance.
            false
        } finally {
            drop(instance)
        }
    }

    private fun drop(instance: FirebaseFirestore) {
        synchronized(lock) { if (current === instance) current = null }
    }

    private companion object {
        const val DENIALS = 16
    }
}
