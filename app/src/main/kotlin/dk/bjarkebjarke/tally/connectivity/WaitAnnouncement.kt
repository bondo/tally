package dk.bjarkebjarke.tally.connectivity

/**
 * Whether TalkBack is still to be told of the waiting icon (SYNC-01.8, M2-412.3.1): once for each wait, on whichever
 * screen shows it first. A wait lasts while a change is long unsent, also while the phone is offline.
 */
class WaitAnnouncement {
    var due = true
        private set

    fun said() {
        due = false
    }

    fun waitEnded() {
        due = true
    }
}
