package dk.bjarkebjarke.tally

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-190

/** #1209: the app's process, where its Auth runs in a flow test, keeps no HTTP connection to the emulator. */
@RunWith(AndroidJUnit4::class)
class KeptConnectionTest {
    @Test
    fun theTestProcessKeepsNoHttpConnection() {
        assertEquals("false", System.getProperty("http.keepAlive"))
    }
}
