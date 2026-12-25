package dk.bjarkebjarke.tally.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer

// trace: M2-156.1.1 M2-299

/** [SlowLink] itself, with a plain server behind it, and the app of a link: no emulator. */
@RunWith(AndroidJUnit4::class)
class SlowLinkTest {
    @Test
    fun aFailureInBeforeSendingIsHandedOnAndTheRequestStillGoesToTheServer() =
        listOf(IllegalStateException("HTTP 499"), IOException("refused")).forEach { failure ->
            linked { link, client, server ->
                val changed = link.beforeSending(REQUEST) { throw failure }
                client.getOutputStream().write(REQUEST.toByteArray())
                val received = ByteArray(REQUEST.length)
                DataInputStream(server.getInputStream()).readFully(received)
                assertEquals(REQUEST, String(received))
                val handedOn = runCatching { runBlocking { withTimeout(TIMEOUT_MS.toLong()) { changed.await() } } }
                assertEquals(failure.message, handedOn.exceptionOrNull()?.message)
            }
        }

    @Test
    fun onlyALostMessageOnAStreamUsedBeforeIsLeftOut() {
        val frames = ServerFrames()

        fun passed(vararg sent: ByteArray): List<String> {
            val got = mutableListOf<String>()
            val from = ByteArrayInputStream(sent.fold(ByteArray(0), ByteArray::plus))
            runCatching { frames.read(from) { got += String(it, Charsets.ISO_8859_1) } } // till the stream ends
            return got
        }

        fun frame(
            type: Int,
            stream: Int,
            payload: ByteArray,
        ) = ByteBuffer
            .allocate(9 + payload.size)
            .putInt(payload.size shl 8 or type)
            .put(0)
            .putInt(stream)
            .put(payload)
            .array()

        fun message(text: String) =
            ByteBuffer
                .allocate(5 + text.length)
                .put(0)
                .putInt(text.length)
                .put(text.toByteArray())
                .array()

        val kept = message("lists/one")
        val both = message("users/bob") + kept
        val headers = frame(1, 3, "users/bob".toByteArray())
        passed(frame(0, 3, kept))
        frames.lose("users/bob")
        assertEquals(
            listOf(frame(0, 3, kept), headers, frame(0, 5, both)).map { String(it, Charsets.ISO_8859_1) },
            passed(frame(0, 3, both), headers, frame(0, 5, both)),
        )
    }

    @Test
    fun twoLinksThatGetTheSamePortHaveAnAppEach() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val apps = List(2) { FirebaseEmulator.slowApp(context, PORT) }
        assertNotSame(apps.first(), apps.last())
        assertEquals(
            List(2) { "127.0.0.1:$PORT" },
            apps.map { FirebaseFirestore.getInstance(it).firestoreSettings.host },
        )
    }

    /** [block] with a [SlowLink], its client's end and its server's. */
    private fun linked(block: (SlowLink, Socket, Socket) -> Unit) {
        val loopback = InetAddress.getByName("127.0.0.1")
        ServerSocket(0, 1, loopback).use { listening ->
            listening.soTimeout = TIMEOUT_MS
            SlowLink("127.0.0.1", listening.localPort, delayMs = 0).use { link ->
                Socket(loopback, link.localPort).use { client ->
                    listening.accept().use { server ->
                        server.soTimeout = TIMEOUT_MS
                        block(link, client, server)
                    }
                }
            }
        }
    }

    private companion object {
        const val REQUEST = "/lists/one"
        const val PORT = 1
        const val TIMEOUT_MS = 5_000
    }
}
