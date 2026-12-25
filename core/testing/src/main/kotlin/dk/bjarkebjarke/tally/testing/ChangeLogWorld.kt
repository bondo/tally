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

    suspend fun stopSharing()

    /** [member] leaves the household. */
    suspend fun leave()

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
