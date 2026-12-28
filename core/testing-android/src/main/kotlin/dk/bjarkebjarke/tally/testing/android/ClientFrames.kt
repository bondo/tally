package dk.bjarkebjarke.tally.testing.android

import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicReference

/**
 * The HTTP/2 bytes a client sends, on their way to [server] frame by frame, each through the [hold] of the moment. The
 * connection preface passes as it came.
 */
internal class ClientFrames(
    private val server: OutputStream,
    private val hold: AtomicReference<HeldStream?>,
) : OutputStream() {
    private var waiting = ByteArray(0)
    private var preface = PREFACE_BYTES

    override fun write(byte: Int) = write(byteArrayOf(byte.toByte()), 0, 1)

    override fun write(
        bytes: ByteArray,
        offset: Int,
        length: Int,
    ) {
        waiting += bytes.copyOfRange(offset, offset + length)
        val opening = minOf(preface, waiting.size)
        server.write(waiting, 0, opening)
        preface -= opening
        var at = opening
        while (waiting.size - at >= HEADER_BYTES) {
            val size = HEADER_BYTES + (ByteBuffer.wrap(waiting, at, Int.SIZE_BYTES).int ushr Byte.SIZE_BITS)
            if (waiting.size - at < size) break
            val frame = waiting.copyOfRange(at, at + size)
            hold.get()?.pass(frame, server) ?: server.write(frame)
            at += size
        }
        waiting = waiting.copyOfRange(at, waiting.size)
    }

    private companion object {
        const val PREFACE_BYTES = 24
        const val HEADER_BYTES = 9
    }
}
