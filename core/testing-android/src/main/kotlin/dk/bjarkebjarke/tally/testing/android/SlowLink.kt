package dk.bjarkebjarke.tally.testing.android

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.completeWith
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * A TCP forwarder on this device's loopback to [host]:[port] that hands every byte from the server on [delayMs] late,
 * in order: a link with a slow answer (M2-166). Bytes to the server are held only by [stall]. Between [cut] and
 * [restore] it is a lost connection (M2-176.1), between [stall] and [restore] one that is open and lets nothing through
 * to the server (M2-156.1), and [beforeSending] does something at the moment a request leaves the phone (M2-156.1).
 * With [framed], for a server that speaks HTTP/2 without TLS, [loseFromServer] makes a listener lag (M2-299) and
 * [holdToServer] keeps one request stream back while the others pass (M2-228).
 */
class SlowLink(
    private val host: String,
    private val port: Int,
    @Volatile var delayMs: Long,
    private val framed: Boolean = false,
) : Closeable {
    private val server = ServerSocket(0, BACKLOG, InetAddress.getByName("127.0.0.1"))
    private val sockets = CopyOnWriteArrayList<Socket>()

    @Volatile private var down = false

    @Volatile private var stalled = false

    private val awaited = AtomicReference<Awaited?>(null)
    private val frames = ServerFrames()
    private val toServer = AtomicReference<HeldStream?>(null)

    /**
     * From now on the server's gRPC messages that hold [text] (ASCII) on a stream it has used before never reach the
     * client: a listener that hears no more of a change, while calls opened from here on are answered.
     */
    fun loseFromServer(text: String) = frames.lose(text)

    /** The client's stream that next sends [text] (ASCII) waits from then till [HeldStream.release]; needs [framed]. */
    fun holdToServer(text: String) = HeldStream(text).also(toServer::set)

    private class Awaited(
        val text: String,
        private val change: () -> Unit,
    ) {
        val done = CompletableDeferred<Unit>()

        fun run() = done.completeWith(runCatching(change))
    }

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
        thread(isDaemon = true) { untilClosed { send(client, upstream) } }
        val held = LinkedBlockingQueue<Pair<Long, ByteArray>>()
        thread(isDaemon = true) {
            untilClosed {
                val hold = { bytes: ByteArray -> held.put(System.nanoTime() + delayMs * NANOS_PER_MS to bytes) }
                if (framed) frames.read(upstream.getInputStream(), hold) else read(upstream.getInputStream(), hold)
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

    private fun read(
        from: InputStream,
        hold: (ByteArray) -> Unit,
    ) {
        val buffer = ByteArray(BUFFER_BYTES)
        while (true) {
            val count = from.read(buffer)
            if (count < 0) break
            hold(buffer.copyOf(count))
        }
    }

    /** The client's bytes to [upstream]; the end of the last read is kept, as a text can come in two. */
    private fun send(
        client: Socket,
        upstream: Socket,
    ) {
        val buffer = ByteArray(BUFFER_BYTES)
        var seen = ""
        val out = upstream.getOutputStream().let { if (framed) ClientFrames(it, toServer) else it }
        while (true) {
            val count = client.getInputStream().read(buffer)
            if (count < 0) break
            val before = seen.length
            seen += String(buffer, 0, count, Charsets.ISO_8859_1)
            val found = awaited.get()?.takeIf { seen.lastIndexOf(it.text) + it.text.length > before && it.text in seen }
            if (found != null && awaited.compareAndSet(found, null)) found.run()
            seen = seen.takeLast(KEPT_CHARS)
            while (stalled) Thread.sleep(STALL_POLL_MS)
            out.write(buffer, 0, count)
        }
    }

    /**
     * Runs [run] once, when the client next sends [text] (ASCII, at most [KEPT_CHARS] long) and before the server gets
     * the end of it: a document's name is readable in the request that writes it, a [cut] in [run] loses that request.
     * The answer throws what [run] threw to who awaits it: uncaught on the link's thread, that would end the test
     * process. One at a time: a second call replaces one that still waits, whose answer then never comes.
     */
    fun beforeSending(
        text: String,
        run: () -> Unit,
    ): Deferred<Unit> = Awaited(text, run).also(awaited::set).done

    /** A socket closed by either end, or by [close], ends its thread. */
    private fun untilClosed(block: () -> Unit) {
        try {
            block()
        } catch (expected: IOException) {
            return
        }
    }

    /** Closes every connection, and each new one at once, till [restore]. */
    fun cut(refuseNew: Boolean = true) {
        down = refuseNew
        sockets.forEach { it.close() }
    }

    /** Keeps the client's bytes, in order, till [restore]. */
    fun stall() {
        stalled = true
    }

    fun restore() {
        down = false
        stalled = false
    }

    override fun close() {
        stalled = false // ends the threads that wait
        server.close()
        sockets.forEach { it.close() }
    }

    private companion object {
        const val BACKLOG = 8
        const val BUFFER_BYTES = 8_192
        const val KEPT_CHARS = 200
        const val STALL_POLL_MS = 20L
        const val NANOS_PER_MS = 1_000_000L
    }
}
