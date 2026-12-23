package dk.bjarkebjarke.tally

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.net.URL

// trace: M2-190

/** #1209: the app's process, where its Auth runs in a flow test, keeps no HTTP connection to the emulator. */
@RunWith(AndroidJUnit4::class)
class KeptConnectionTest {
    @Test
    fun anHttpConnectionOfTheTestProcessAsksTheServerToCloseIt() {
        val connection = URL("http://10.0.2.2:9099/").openConnection()

        assertEquals("close", connection.getRequestProperty("Connection"))
    }
}
