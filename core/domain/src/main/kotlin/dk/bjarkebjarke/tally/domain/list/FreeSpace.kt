package dk.bjarkebjarke.tally.domain.list

/**
 * How much space must be free on the phone for a change to be handed to Firestore, which ends the app when it cannot
 * write one (M2-372, RA-03).
 */
object FreeSpace {
    /**
     * 1 MiB, in bytes. In the trial (#1764), on lists of up to 2000 items and with up to 300 changes unsent, one
     * change took at most 104 KiB while it was written and ten quick ones 116 KiB, and Firestore ended the app only
     * with 96 KiB or less left. The rest is for other phones' file systems and for what else writes meanwhile.
     */
    const val LEAST: Long = 1L shl 20

    /** Whether [bytes], what the app may still use, is enough for a change. */
    fun enough(bytes: Long): Boolean = bytes >= LEAST
}
