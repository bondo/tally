package dk.bjarkebjarke.tally.testing.android

import kotlinx.coroutines.CompletableDeferred
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer

/**
 * One client stream's DATA kept back from the server, for [SlowLink.holdToServer] (M2-228): from the first DATA frame
 * that holds [text] on, while every other stream goes on. [held] completes at that frame; [release] sends what was
 * kept, in order. A stream is of one connection: what a new one carries passes.
 */
class HeldStream(
    val text: String,
) {
    val held = CompletableDeferred<Unit>()

    private val kept = ByteArrayOutputStream()
    private var to: OutputStream? = null
    private var stream = 0
    private var released = false

    /** Writes [frame] to [server], unless it is DATA of the held stream. */
    @Synchronized
    fun pass(
        frame: ByteArray,
        server: OutputStream,
    ) {
        val id = ByteBuffer.wrap(frame, STREAM_AT, Int.SIZE_BYTES).int
        val data = frame[TYPE_AT].toInt() == DATA && !released
        if (data && to == null && text in String(frame, HEADER_BYTES, frame.size - HEADER_BYTES, Charsets.ISO_8859_1)) {
            to = server
            stream = id
            held.complete(Unit)
        }
        if (data && to === server && stream == id) kept.write(frame) else server.write(frame)
    }

    @Synchronized
    fun release() {
        released = true
        to?.write(kept.toByteArray())
    }

    private companion object {
        const val DATA = 0
        const val TYPE_AT = 3
        const val STREAM_AT = 5
        const val HEADER_BYTES = 9
    }
}
