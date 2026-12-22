package dk.bjarkebjarke.tally

import android.content.Context
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dk.bjarkebjarke.tally.signin.SIGN_IN_EMAIL_BUTTON_TAG
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.TimeUnit

// trace: M2-125

/**
 * M2-125 (#1228): a wait for a list on the server that times out says what it saw: the list it waited for, what the
 * emulator holds, what the app had sent and the screen. The negative cases: a list the server holds is answered with
 * its id, and one marked as being deleted is not, and is shown as such.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class ListWaitReportTest {
    @get:Rule(order = 0)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private val steps = JourneySteps(compose, ApplicationProvider.getApplicationContext<Context>()) {}
    private val suffix = UUID.randomUUID().toString().take(SUFFIX)
    private val seeded = mutableListOf<String>()

    /** P15: ATF checks run before every action of every test in this class. */
    @Before
    fun setUp() {
        EmulatorRest.requireRunning()
        compose.enableAccessibilityChecks()
    }

    @After
    fun tearDown() {
        seeded.forEach {
            EmulatorRest.commitAsAdmin(JSONObject().put("delete", EmulatorRest.document(it)), idempotent = true)
        }
        FirebaseAuth.getInstance().signOut()
    }

    @Test
    fun aListTheServerHoldsIsAnsweredWithItsId() {
        steps.awaitTag(SIGN_IN_EMAIL_BUTTON_TAG)
        val id = seed("Held $suffix")
        assertEquals(id, steps.awaitListId("Held $suffix"))
        compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()
    }

    @Test
    fun aTimedOutWaitNamesTheListTheEmulatorsListsAndTheScreen() {
        steps.awaitTag(SIGN_IN_EMAIL_BUTTON_TAG)
        seed("Other $suffix")
        seed("Doomed $suffix", deleting = true)
        val message = messageOfTheWaitFor("Doomed $suffix")
        assertContains(message, "the list \"Doomed $suffix\"")
        assertContains(message, "Other $suffix")
        assertContains(message, "Doomed $suffix (deleting)")
        assertContains(message, "polls: ")
        assertContains(message, "writes: no signed-in user")
        assertContains(message, SIGN_IN_EMAIL_BUTTON_TAG)
    }

    @Test
    fun aReadThatAlwaysFailsIsReportedWithTheWait() {
        steps.awaitTag(SIGN_IN_EMAIL_BUTTON_TAG)
        val failure =
            runCatching {
                steps.awaitListId("Unread $suffix", SHORT_MS) { throw IOException("no answer $suffix") }
            }.exceptionOrNull()
        assertNotNull("the wait must fail", failure)
        val message = failure!!.message.orEmpty()
        assertContains(message, "the list \"Unread $suffix\"")
        assertContains(message, "last failed read: java.io.IOException: no answer $suffix")
    }

    @Test
    fun aReadThatFailsOnceIsAFailedPollAndTheNextOneAnswers() {
        steps.awaitTag(SIGN_IN_EMAIL_BUTTON_TAG)
        var reads = 0
        val id =
            steps.awaitListId("Late $suffix", SHORT_MS) {
                reads++
                if (reads == 1) throw IOException("no answer")
                "late-$suffix"
            }
        assertEquals("late-$suffix", id)
        assertEquals(2, reads)
        compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()
    }

    // What the shared REST helper throws: a read with no answer, and an error answer (M2-120.3).
    @Test
    fun theSharedHelpersFailuresAreFailedPollsAndTheNextOneAnswers() {
        steps.awaitTag(SIGN_IN_EMAIL_BUTTON_TAG)
        val failures =
            ArrayDeque(
                listOf(
                    AssertionError("no answer", SocketTimeoutException("Read timed out")),
                    IllegalStateException("Reading lists failed: HTTP 500"),
                ),
            )
        val id =
            steps.awaitListId("Busy $suffix", SHORT_MS) {
                failures.removeFirstOrNull()?.let { failure -> throw failure }
                "busy-$suffix"
            }
        assertEquals("busy-$suffix", id)
        compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()
    }

    @Test
    fun anyOtherFailureOfAReadEndsTheWaitAtOnce() {
        steps.awaitTag(SIGN_IN_EMAIL_BUTTON_TAG)
        var reads = 0
        val failure =
            runCatching {
                steps.awaitListId("Broken $suffix", SHORT_MS) {
                    reads++
                    throw IllegalArgumentException("broken")
                }
            }.exceptionOrNull()
        assertTrue("$failure", failure is IllegalArgumentException)
        assertEquals(1, reads)
    }

    @Test
    fun aTimedOutWaitSaysWhetherTheAppsWritesWereAcknowledged() {
        val email = "list-wait-${UUID.randomUUID()}@example.com"
        steps.createAccount(email, PASSWORD, NAME)
        steps.verifyEmail(email)
        steps.saveNameIfAsked(NAME)
        // The name is saved without waiting for the server: let it be answered before asking what is unsent.
        Tasks.await(FirebaseFirestore.getInstance().waitForPendingWrites(), NETWORK_SECONDS, TimeUnit.SECONDS)

        val acknowledged = messageOfTheWaitFor("Missing $suffix")
        assertContains(acknowledged, "writes: all acknowledged")
        assertContains(acknowledged, "email_verified claim: true")

        val firestore = FirebaseFirestore.getInstance()
        Tasks.await(firestore.disableNetwork(), NETWORK_SECONDS, TimeUnit.SECONDS)
        try {
            // Never awaited: offline it is not answered. The rules deny it once the network is back.
            firestore.document("lists/unsent-$suffix").set(mapOf("name" to "Unsent"))
            assertContains(messageOfTheWaitFor("Missing $suffix"), "writes: not acknowledged in ")
        } finally {
            Tasks.await(firestore.enableNetwork(), NETWORK_SECONDS, TimeUnit.SECONDS)
        }
    }

    private fun seed(
        name: String,
        deleting: Boolean = false,
    ): String {
        val id = "wait-${UUID.randomUUID()}"
        EmulatorRest.seedFields("lists/$id", mapOf("name" to name, "deleting" to deleting))
        seeded += "lists/$id"
        return id
    }

    private fun messageOfTheWaitFor(name: String): String {
        val failure = runCatching { steps.awaitListId(name, SHORT_MS) }.exceptionOrNull()
        assertNotNull("the wait for $name must fail", failure)
        return failure!!.message.orEmpty()
    }

    private fun assertContains(
        message: String,
        part: String,
    ) = assertTrue("missing \"$part\" in: $message", message.contains(part))

    private companion object {
        const val PASSWORD = "correct-horse-battery"
        const val NAME = "Alma Andersen"
        const val SUFFIX = 6
        const val SHORT_MS = 2_000L
        const val NETWORK_SECONDS = 10L
    }
}
