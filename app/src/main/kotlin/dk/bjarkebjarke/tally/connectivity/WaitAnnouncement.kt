package dk.bjarkebjarke.tally.connectivity

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Whether TalkBack is still to be told of the waiting icon (SYNC-01.8, M2-412.3.1): once for each wait, on whichever
 * screen shows it first. A wait lasts while a change is long unsent, also while the phone is offline. Only a wait that
 * goes on is due or can be said: a screen may still draw the icon of one that ended while the app was away (R1-01).
 */
class WaitAnnouncement {
    // Compose state, as in Heard, so that what holds it stays stable
    private var waiting by mutableStateOf(false)
    private var told by mutableStateOf(false)

    val due get() = waiting && !told

    fun said() {
        if (waiting) told = true
    }

    fun waitBegan() {
        waiting = true
    }

    fun waitEnded() {
        waiting = false
        told = false
    }
}
