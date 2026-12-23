package dk.bjarkebjarke.tally.data

import java.io.Closeable
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * M2-190 (#1209): what the Auth emulator does when a POST reaches a kept connection just as its idle timer closes it,
 * without the wait. It answers the first request of each connection and keeps it, then closes it without an answer
 * when a second one arrives.
 */
class DropsKeptConnectionServer : Closeable {
    private val socket = ServerSocket(0, BACKLOG, InetAddress.getByName(LOOPBACK))

    val url = "http://$LOOPBACK:${socket.localPort}/"

    init {
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { serve(client) } }
            }
        }
    }

    private fun serve(client: Socket) =
        client.use {
            val input = it.getInputStream()
            readRequest(input)
            it.getOutputStream().write(ANSWER.toByteArray())
            readRequest(input)
        }

    private fun readRequest(input: InputStream) {
        var length = 0
        while (true) {
            val line = readLine(input)
            if (line.isEmpty()) break
            if (line.startsWith(LENGTH, ignoreCase = true)) length = line.substring(LENGTH.length).trim().toInt()
        }
        repeat(length) { input.read() }
    }

    private fun readLine(input: InputStream): String {
        val line = StringBuilder()
        while (true) {
            val byte = input.read()
            if (byte < 0 || byte == '\n'.code) return line.toString().trimEnd('\r')
            line.append(byte.toChar())
        }
    }

    override fun close() = socket.close()

    private companion object {
        const val LOOPBACK = "127.0.0.1"
        const val BACKLOG = 4
        const val LENGTH = "Content-Length:"
        const val ANSWER =
            "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nKeep-Alive: timeout=5\r\nConnection: keep-alive\r\n\r\n{}"
    }
}
