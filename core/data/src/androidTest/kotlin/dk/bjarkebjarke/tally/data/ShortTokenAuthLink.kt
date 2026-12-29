package dk.bjarkebjarke.tally.data

import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * An HTTP forwarder on this device's loopback to the Auth emulator under which every ID token has run out as soon as
 * the phone has it (M2-366), unless [runsOut] is false. The emulator's last an hour, longer than a test can wait.
 * [link] and [lookups] make the whole connection, or only the reading of the account (what `reload` asks for), lost or
 * silent. One request per connection.
 */
class ShortTokenAuthLink : Closeable {
    enum class State { UP, CUT, SILENT }

    /** [State.CUT] closes a request unanswered, as a lost connection; [State.SILENT] never answers it. */
    @Volatile var link = State.UP

    /** As [link], for the account lookups alone. */
    @Volatile var lookups = State.UP

    /** False leaves a token its hour (M2-342), so one that still holds can be had from the same Auth. */
    @Volatile var runsOut = true

    /** True cuts the whole [link] once the next token grant has been asked for, which is still answered. */
    @Volatile var cutAfterNextToken = false

    private val cut = AtomicInteger()
    private val lostTokens = AtomicInteger()

    /** How many account lookups [State.CUT] has closed unanswered. */
    val cutLookups: Int get() = cut.get()

    /** How many token grants [State.CUT] has closed unanswered. */
    val cutTokens: Int get() = lostTokens.get()

    private val server = ServerSocket(0, BACKLOG, InetAddress.getByName("127.0.0.1"))
    private val sockets = CopyOnWriteArrayList<Socket>()

    /** The loopback port to point Auth at. */
    val localPort: Int = server.localPort

    init {
        thread(isDaemon = true) {
            untilClosed {
                while (true) {
                    val client = server.accept().also { sockets += it }
                    // A failure closes the client, so the SDK fails at once; only SILENT leaves it open.
                    thread(isDaemon = true) {
                        untilClosed {
                            try {
                                answer(client)
                            } catch (expected: IOException) {
                                client.close()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun answer(client: Socket) {
        val input = client.getInputStream()
        val (method, path) = line(input).split(" ")
        val headers = generateSequence { line(input).ifEmpty { null } }.map { it.split(":", limit = 2) }.toList()
        val length =
            headers
                .firstOrNull { it[0].equals("Content-Length", true) }
                ?.get(1)
                ?.trim()
                ?.toInt() ?: 0
        val body = ByteArray(length)
        var read = 0
        while (read < length) {
            val count = input.read(body, read, length - read)
            if (count < 0) throw IOException("The request ended early")
            read += count
        }
        val lookup = LOOKUPS.any { it in path }
        val state = if (link == State.UP && lookup) lookups else link
        val grant = "securetoken" in path
        // Set before the answer is sent, so no request beats it.
        if (grant && state == State.UP && cutAfterNextToken) link = State.CUT
        if (state == State.UP) forward(client, method, path, headers, body)
        if (state == State.CUT) {
            client.close()
            if (lookup) cut.incrementAndGet()
            if (grant) lostTokens.incrementAndGet()
        } // SILENT: held open until close()
    }

    private fun forward(
        client: Socket,
        method: String,
        path: String,
        headers: List<List<String>>,
        body: ByteArray,
    ) {
        val url = URL("http://${EmulatorRest.HOST}:${EmulatorRest.AUTH_PORT}$path")
        val upstream = url.openConnection() as HttpURLConnection
        upstream.requestMethod = method
        upstream.setRequestProperty("Connection", "close") // no kept connection for the emulator to drop (#1209)
        headers
            .filterNot { header -> OWN_HEADERS.any { header[0].equals(it, true) } }
            .forEach { upstream.addRequestProperty(it[0], it[1].trim()) }
        if (body.isNotEmpty()) {
            upstream.doOutput = true
            upstream.outputStream.use { it.write(body) }
        }
        val status = upstream.responseCode
        val stream = if (status < HttpURLConnection.HTTP_BAD_REQUEST) upstream.inputStream else upstream.errorStream
        val text = stream?.use { it.readBytes().decodeToString() }.orEmpty()
        val cutShort = LIFETIME.replace(text) { "\"${it.groupValues[1]}\":\"$SECONDS\"" }
        val answer = (if (runsOut) cutShort else text).encodeToByteArray()
        val head =
            "HTTP/1.1 $status Answer\r\nContent-Type: application/json\r\n" +
                "Content-Length: ${answer.size}\r\nConnection: close\r\n\r\n"
        client.getOutputStream().write(head.encodeToByteArray() + answer)
        client.close()
    }

    /** One header line, without its CRLF. */
    private fun line(input: InputStream): String {
        val line = ByteArrayOutputStream()
        while (true) {
            val byte = input.read()
            if (byte < 0) throw IOException("The request ended early")
            if (byte == '\n'.code) return line.toString().trimEnd('\r')
            line.write(byte)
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

    override fun close() {
        server.close()
        sockets.forEach { it.close() }
    }

    private companion object {
        const val BACKLOG = 8

        /** Under the SDK's margin of 5 minutes, so it asks for a new token at every read. */
        const val SECONDS = 1
        val LIFETIME = Regex("\"(expiresIn|expires_in)\"\\s*:\\s*\"?\\d+\"?")
        val LOOKUPS = listOf("getAccountInfo", "accounts:lookup")
        val OWN_HEADERS = listOf("Host", "Content-Length", "Connection", "Accept-Encoding")
    }
}
