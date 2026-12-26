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
 * tried here: it lists a connection whatever its port (`netstat` without `-a` leaves ports such as Auth's 9099 out).
 */
@RunWith(AndroidJUnit4::class)
class TcpConnectionsTest {
    @Test
    fun aConnectionOfThisProcessIsListedAndTheReportReadsTheList() {
        val loopback = InetAddress.getByName("127.0.0.1")
        ServerSocket(PORT, 1, loopback).use { server ->
            Socket(loopback, server.localPort).use {
                val connections = tcpConnections()

                assertTrue(connections, connections.contains(":$PORT "))
                val report = stuckReport(connections, emptyList())
                assertFalse(report, report.contains("not read"))
            }
        }
    }

    private companion object {
        // Below 0x1000, so that netstat without -a does not show it, and no emulator's or server's port.
        const val PORT = 3_001
    }
}
