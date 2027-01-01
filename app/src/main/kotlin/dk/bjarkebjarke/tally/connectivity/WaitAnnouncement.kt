package dk.bjarkebjarke.tally.connectivity

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Whether TalkBack is still to be told of the waiting icon (SYNC-01.8, M2-412.3.1): once for each wait, on whichever
 * screen shows it first. A wait lasts while a change is long unsent, also while the phone is offline.
 */
class WaitAnnouncement {
    // Compose state, as in Heard, so that what holds it stays stable
    var due by mutableStateOf(true)
        private set

    fun said() {
        due = false
    }

    fun waitEnded() {
        due = true
    }
}
