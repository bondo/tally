package dk.bjarkebjarke.tally

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.testing.stuckReport
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

// trace: M2-360

/**
 * #1651: the report of a stuck end of session reads the connections only when a test is already failing, so the read is
 * tried here: it lists a connection whatever its remote port (`netstat` without `-a` leaves ports such as Auth's 9099
 * out) and its address whole (without `-W` it is cut at 23 characters).
 */
@RunWith(AndroidJUnit4::class)
class TcpConnectionsTest {
    @Test
    fun aConnectionOfThisProcessIsListedAndTheReportReadsTheList() {
        val address = InetAddress.getByName(ADDRESS)
        ServerSocket(PORT, 1, address).use {
            Socket(address, PORT).use {
                val connections = tcpConnections()

                // The foreign column: the server's own row has the port in the local one.
                val connected = Regex("${Regex.escape("$ADDRESS:$PORT")} +ESTABLISHED")
                assertTrue(connections, connected.containsMatchIn(connections))
                val report = stuckReport(connections, emptyList())
                assertFalse(report, report.contains("not read"))
            }
        }
    }

    private companion object {
        // A loopback address long enough that netstat without -W cuts it, written as IPv4-mapped IPv6.
        const val ADDRESS = "127.100.100.100"

        // netstat without -a leaves out a remote port with none of the bits 0x70 set: 0x0C00 has none.
        const val PORT = 3_072
    }
}
