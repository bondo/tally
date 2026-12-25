package dk.bjarkebjarke.tally.data.household

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dk.bjarkebjarke.tally.data.account.FirestoreProfileRepository
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.testing.android.PollClock
import dk.bjarkebjarke.tally.testing.android.firestoreLogSince
import dk.bjarkebjarke.tally.testing.android.pollUntil
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-228

/**
 * M2-228 (#1453): a Create household that does not create says why in the log, as the screen only says that it failed.
 * The negative case: one that creates says nothing.
 */
@RunWith(AndroidJUnit4::class)
class CreateReportEmulatorTest {
    private val on = HouseholdsEmulatorFixture()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    @Test
    fun aDeniedCreateLogsItsStatus() =
        on.emulatorTest {
            on.signIn("Ann")
            val since = System.currentTimeMillis()
            // Over the rules' 50 code points; the screen refuses it before the call.
            assertEquals(Membership.Failed, on.households.create("n".repeat(51)))
            // The status, then the SDK's message, which starts with it: without the message the line ends there.
            assertLogged(since, "create household: PERMISSION_DENIED PERMISSION_DENIED")
        }

    @Test
    fun aCreateRefusedBeforeWritingLogsTheRefusal() =
        on.emulatorTest {
            on.signIn("Bob", nameSaved = false)
            val since = System.currentTimeMillis()
            assertEquals(Membership.Failed, on.households.create("Home"))
            assertLogged(since, "create household: refused before writing: Failed")
        }

    @Test
    fun aCreateWithNobodySignedInLogsThat() =
        on.emulatorTest {
            on.auth.signOut()
            val since = System.currentTimeMillis()
            assertEquals(Membership.Failed, on.households.create("Home"))
            assertLogged(since, "create household: nobody is signed in")
        }

    @Test
    fun aCreateThatCannotSendWhatIsQueuedLogsThat() =
        on.emulatorTest {
            on.signIn("Dan", nameSaved = false)
            on.withLinkedPhone("Dan") { phone ->
                phone.link.cut()
                FirestoreProfileRepository(phone.session, phone.auth).saveName("Dan")
                val since = System.currentTimeMillis()
                assertEquals(Membership.Failed, phone.households.create("Home"))
                assertLogged(since, "create household: queued writes not sent")
            }
        }

    @Test
    fun aCreateThatSucceedsLogsNothing() =
        on.emulatorTest {
            on.signIn("Cat")
            val since = System.currentTimeMillis()
            on.member(on.households.create("Home"))
            // A later line has arrived, so any line of the create has too.
            Log.w(LOG_TAG, MARKER)
            assertLogged(since, MARKER)
            assertFalse(log(since).contains("create household"))
        }

    private fun assertLogged(
        since: Long,
        line: String,
    ) {
        // logd takes a written line in a moment later.
        val log = pollUntil(LOG_WAIT_MS, DeviceClock, { log(since) }) { line in it }
        assertTrue("$line not in the log: ${log(since)}", log != null)
    }

    private fun log(since: Long): String {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        return android.os.ParcelFileDescriptor
            .AutoCloseInputStream(automation.executeShellCommand(firestoreLogSince(since)))
            .use { it.readBytes().decodeToString() }
    }

    private object DeviceClock : PollClock {
        override fun now() = SystemClock.elapsedRealtime()

        override fun pause() = SystemClock.sleep(POLL_MS)
    }

    private companion object {
        const val LOG_WAIT_MS = 2_000L
        const val POLL_MS = 100L
        const val MARKER = "M2-228 marker"
    }
}
