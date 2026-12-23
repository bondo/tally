package dk.bjarkebjarke.tally.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.net.HttpURLConnection
import java.net.URL

// trace: M2-190

/**
 * #1209: the Auth SDK sends its POSTs with a fixed length, which the platform cannot send again, so one sent on a
 * connection the emulator is closing ends with "unexpected end of stream". This process keeps no connection.
 */
@RunWith(AndroidJUnit4::class)
class KeptConnectionEmulatorTest {
    @Test
    fun aSecondPostIsNotSentOnAConnectionTheServerDrops() {
        DropsKeptConnectionServer().use { server ->
            assertEquals(HttpURLConnection.HTTP_OK, post(server.url))

            assertEquals(HttpURLConnection.HTTP_OK, post(server.url))
        }
    }

    /** As the Auth SDK sends a request. */
    private fun post(url: String): Int {
        val body = "{}".toByteArray()
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.doOutput = true
        connection.setFixedLengthStreamingMode(body.size)
        connection.outputStream.use { it.write(body) }
        val code = connection.responseCode
        connection.inputStream.use { it.readBytes() }
        return code
    }

    private companion object {
        const val TIMEOUT_MS = 10_000
    }
}
