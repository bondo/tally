package dk.bjarkebjarke.tally.data.household

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.testing.android.firestoreLogSince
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
            assertLogged(since, "create household: PERMISSION_DENIED")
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
    fun aCreateThatSucceedsLogsNothing() =
        on.emulatorTest {
            on.signIn("Cat")
            val since = System.currentTimeMillis()
            on.member(on.households.create("Home"))
            assertFalse(log(since).contains("create household"))
        }

    private fun assertLogged(
        since: Long,
        line: String,
    ) {
        val log = log(since)
        assertTrue("$line not in: $log", log.contains(line))
    }

    private fun log(since: Long): String {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        return android.os.ParcelFileDescriptor
            .AutoCloseInputStream(automation.executeShellCommand(firestoreLogSince(since)))
            .use { it.readBytes().decodeToString() }
    }
}
