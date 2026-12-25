package dk.bjarkebjarke.tally.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/** The partial-read notice (LIST-01.9): TalkBack reads it again when [told] changes; [retrying], its button is off. */
data class PartialNotice(
    val told: Int,
    val retrying: Boolean = false,
)

/**
 * When the notice shows for one user and household (LIST-01.15): from the first overview that is partial with no check
 * running, for as long as it stays partial; never once a household notice has been pending. [next] numbers what is new
 * to read out.
 */
internal class NoticeEpisode(
    private val next: () -> Int,
) {
    var told: Int? = null
        private set
    private var blocked = false

    /** A household notice is pending (LIST-01.15). */
    fun block() {
        blocked = true
        told = null
    }

    fun update(
        partial: Boolean,
        checking: Boolean,
        pending: Boolean,
    ): Int? {
        if (pending) block()
        if (blocked || !partial) {
            told = null
        } else if (told == null && !checking) {
            told = next()
        }
        return told
    }

    /** A "Try again" ended: a notice still showing is read out again (LIST-01.14). */
    fun retryEnded() {
        told = told?.let { next() }
    }
}

/**
 * The [PartialNotice] TalkBack has had: [told] is the last whose card left the screen. The view model holds it, as it
 * numbers the notices: it lasts over a rotation and a visit to a list, and starts again with the numbers.
 */
class Heard {
    var told by mutableIntStateOf(0)
}
