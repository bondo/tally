package dk.bjarkebjarke.tally.data

import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread

/**
 * A TCP forwarder on this device's loopback to [host]:[port] that hands every byte from the server on [delayMs] late,
 * in order: a link with a slow answer (M2-166). Bytes to the server are not held. Between [cut] and [restore] it is a
 * lost connection (M2-176.1).
 */
class SlowLink(
    private val host: String,
    private val port: Int,
    private val delayMs: Long,
) : Closeable {
    private val server = ServerSocket(0, BACKLOG, InetAddress.getByName("127.0.0.1"))
    private val sockets = CopyOnWriteArrayList<Socket>()

    @Volatile private var down = false

    /** The loopback port to point a client at. */
    val localPort: Int = server.localPort

    init {
        thread(isDaemon = true) {
            untilClosed {
                while (true) {
                    val client = server.accept().also { sockets += it }
                    if (down) client.close() else forward(client, Socket(host, port).also { sockets += it })
                }
            }
        }
    }

    private fun forward(
        client: Socket,
        upstream: Socket,
    ) {
        thread(isDaemon = true) { untilClosed { client.getInputStream().copyTo(upstream.getOutputStream()) } }
        val held = LinkedBlockingQueue<Pair<Long, ByteArray>>()
        thread(isDaemon = true) {
            untilClosed {
                val buffer = ByteArray(BUFFER_BYTES)
                while (true) {
                    val count = upstream.getInputStream().read(buffer)
                    if (count < 0) break
                    held.put(System.nanoTime() + delayMs * NANOS_PER_MS to buffer.copyOf(count))
                }
            }
        }
        thread(isDaemon = true) {
            untilClosed {
                while (true) {
                    val (due, bytes) = held.take()
                    val wait = (due - System.nanoTime()) / NANOS_PER_MS
                    if (wait > 0) Thread.sleep(wait)
                    client.getOutputStream().write(bytes)
                }
            }
        }
    }

    /** A socket closed by either end, or by [close], ends its thread. */
    private fun untilClosed(block: () -> Unit) {
        try {
            block()
        } catch (expected: IOException) {
            return
        }
    }

    /** Closes every connection, and each new one at once, till [restore]. */
    fun cut() {
        down = true
        sockets.forEach { it.close() }
    }

    fun restore() {
        down = false
    }

    override fun close() {
        server.close()
        sockets.forEach { it.close() }
    }

    private companion object {
        const val BACKLOG = 8
        const val BUFFER_BYTES = 8_192
        const val NANOS_PER_MS = 1_000_000L
    }
}
