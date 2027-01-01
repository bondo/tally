package dk.bjarkebjarke.tally.testing.android

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.InputStream
import java.nio.ByteBuffer

/**
 * The HTTP/2 frames a server sends, for [SlowLink.loseFromServer]. A DATA frame's gRPC messages (a flag byte, four
 * bytes of length, the message) that hold the lost text are left out on a stream used before [lose]; every other frame
 * passes as it came, so the headers' compression state stays whole. A message must fit in one frame, so this is for
 * small documents. Stream
 * ids are of one connection: after a reconnect, new calls would lose messages too.
 */
class ServerFrames {
    private class Lost(
        val text: String,
        val lastStream: Int,
    )

    @Volatile private var lost: Lost? = null

    @Volatile private var highestStream = 0

    fun lose(text: String) {
        lost = Lost(text, highestStream)
    }

    /** Hands each frame of [from] to [hold], till the stream ends (an `EOFException`). */
    fun read(
        from: InputStream,
        hold: (ByteArray) -> Unit,
    ) {
        val input = DataInputStream(from)
        while (true) {
            val header = ByteArray(HEADER_BYTES).also(input::readFully)
            val lengthAndType = ByteBuffer.wrap(header).int
            val payload = ByteArray(lengthAndType ushr Byte.SIZE_BITS).also(input::readFully)
            val stream = ByteBuffer.wrap(header, STREAM_AT, Int.SIZE_BYTES).int
            highestStream = maxOf(highestStream, stream)
            val data = lengthAndType and BYTE_MASK == DATA && header[FLAGS_AT].toInt() and PADDED == 0
            val now = lost?.takeIf { data && stream <= it.lastStream }
            hold(if (now == null) header + payload else frame(header, without(payload, now.text)))
        }
    }

    private fun without(
        payload: ByteArray,
        text: String,
    ): ByteArray {
        val kept = ByteArrayOutputStream()
        var at = 0
        while (at < payload.size) {
            val whole = at + PREFIX_BYTES <= payload.size
            val length = if (whole) ByteBuffer.wrap(payload, at + 1, Int.SIZE_BYTES).int else payload.size
            val end = if (length in 0..payload.size - at - PREFIX_BYTES) at + PREFIX_BYTES + length else payload.size
            if (text !in String(payload, at, end - at, Charsets.ISO_8859_1)) kept.write(payload, at, end - at)
            at = end
        }
        return kept.toByteArray()
    }

    /** [header]'s frame with [payload]: the same type, flags and stream. */
    private fun frame(
        header: ByteArray,
        payload: ByteArray,
    ): ByteArray {
        val length = ByteBuffer.allocate(Int.SIZE_BYTES).putInt(payload.size).array()
        return length.copyOfRange(1, Int.SIZE_BYTES) + header.copyOfRange(TYPE_AT, HEADER_BYTES) + payload
    }

    private companion object {
        const val HEADER_BYTES = 9
        const val TYPE_AT = 3
        const val FLAGS_AT = 4
        const val STREAM_AT = 5
        const val PREFIX_BYTES = 5
        const val BYTE_MASK = 0xFF
        const val DATA = 0
        const val PADDED = 0x8
    }
}
