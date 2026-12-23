package dk.bjarkebjarke.tally.testing.android

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// trace: M2-190

class KeptConnectionsTest {
    private val before: String? = System.getProperty(NAME)

    @AfterEach
    fun restore() {
        before?.let { System.setProperty(NAME, it) } ?: System.clearProperty(NAME)
    }

    @Test
    fun `no connection is kept, whatever was set before`() {
        System.setProperty(NAME, "true")

        keepNoHttpConnections()

        assertEquals("false", System.getProperty(NAME))
    }

    private companion object {
        const val NAME = "http.keepAlive"
    }
}
