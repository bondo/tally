package dk.bjarkebjarke.tally.data

import kotlinx.coroutines.CompletableDeferred

/**
 * One client stream's DATA kept back from the server, for [SlowLink.holdToServer] (M2-228): from the first DATA frame
 * that holds [text] on, while every other stream goes on. [held] completes at that frame; [release] sends what was
 * kept, in order.
 */
internal class HeldStream(
    val text: String,
) {
    val held = CompletableDeferred<Unit>()

    fun release() = Unit
}
