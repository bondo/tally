package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.ChangeLogs
import dk.bjarkebjarke.tally.domain.list.LoggedWhat
import dk.bjarkebjarke.tally.domain.list.StepMark

/**
 * One list and its logs, as the contract of [ChangeLogs] needs them: of the fake, or of Firestore on the emulators
 * (M3-24.4.1). At the start the list is [creator]'s own, not shared, with nothing recorded, and every phone online.
 */
interface ChangeLogWorld {
    val creator: String
    val member: String

    /** The logs on [uid]'s phone. */
    fun logs(uid: String): ChangeLogs

    /** [creator] shares the list with the household, [member] in it; again after [stopSharing]. */
    suspend fun share()

    /** [creator] stops sharing the list: it is theirs alone again. */
    suspend fun stopSharing()

    /** [member] leaves the household. */
    suspend fun leave()

    /** [member], who left, joins the household again; the list is still shared. */
    suspend fun comeBack()

    /** The list is now of a newer version: read-only here (LIST-01.8). */
    suspend fun readOnly()

    /** A change of [uid], confirmed by the server, later than every one before; [mark]: an Undo or a Redo. */
    suspend fun write(
        uid: String,
        what: LoggedWhat,
        itemName: String?,
        mark: StepMark? = null,
    )

    /** A change [uid]'s offline phone holds. */
    suspend fun unsent(
        uid: String,
        what: LoggedWhat,
        itemName: String?,
    ): Unsent

    /**
     * Offline, [uid]'s phone knows the list and the others' changes as they were when it lost the network. Back online
     * it sends what it holds. This returns once it has the server's answer, and so do [Unsent.send] and
     * [Unsent.refuse].
     */
    suspend fun online(
        uid: String,
        online: Boolean,
    )

    /** Reads of [uid]'s log fail for others while [fail]. */
    suspend fun failReads(
        uid: String,
        fail: Boolean,
    )

    /** Both bring the phone online, which sends what it holds. */
    interface Unsent {
        suspend fun send()

        suspend fun refuse()
    }
}
