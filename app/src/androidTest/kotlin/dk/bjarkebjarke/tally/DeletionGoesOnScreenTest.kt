package dk.bjarkebjarke.tally

import android.content.Context
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.testing.BindValue
import dagger.hilt.android.testing.BindValueIntoSet
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.UninstallModules
import dk.bjarkebjarke.tally.account.DELETION_GOES_ON_TAG
import dk.bjarkebjarke.tally.data.session.FirestoreEmulator
import dk.bjarkebjarke.tally.domain.account.DeletionMarker
import dk.bjarkebjarke.tally.signin.SIGN_IN_EMAIL_BUTTON_TAG
import dk.bjarkebjarke.tally.testing.android.AuthEmulator
import dk.bjarkebjarke.tally.testing.android.EmulatorAccounts
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import dk.bjarkebjarke.tally.testing.android.SlowLink
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Date
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject

// trace: M3-13.3.1.1 AUTH-04.5

/**
 * M3-13.3.1.1 (F12) on the emulators: a start that goes on with an account deletion says so till the deletion ends,
 * with ATF checks on (P15). That is too fast to be seen, so the connection ([SlowLink]) holds its first write.
 */
@HiltAndroidTest
@UninstallModules(EmulatorSuiteTestModule::class)
@RunWith(AndroidJUnit4::class)
class DeletionGoesOnScreenTest {
    private val link = SlowLink(EmulatorRest.HOST, EmulatorRest.FIRESTORE_PORT, delayMs = 0)

    @BindValue
    @JvmField
    val firestore: FirestoreEmulator = FirestoreEmulator("127.0.0.1", link.localPort)

    @BindValueIntoSet
    @JvmField
    val auth: FirebaseEndpoints = EmulatorSuiteTestModule.authEmulator()

    @get:Rule(order = 0)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    @Inject
    lateinit var marker: DeletionMarker

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val steps = JourneySteps(compose, context) { }

    @Before
    fun setUp() {
        EmulatorRest.requireRunning()
        compose.enableAccessibilityChecks()
    }

    @After
    fun tearDown() {
        link.restore()
        runBlocking { marker.delete() }
        FirebaseAuth.getInstance().signOut()
        link.close()
    }

    @Test
    fun aStartThatGoesOnWithADeletionSaysSo() {
        val uid = signedInWithAnUnfinishedDeletion()
        val sent = link.beforeSending("deleting") { link.stall() } // the flag of the own list
        ActivityScenario.launch(MainActivity::class.java).use {
            steps.await("the deletion's first write") { sent.isCompleted }
            steps.awaitTag(DELETION_GOES_ON_TAG)
            assertTrue("Account's words", steps.has(R.string.delete_account_running))
            reportingAccessibilityFailures { compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks() }
            link.restore()
            steps.awaitTag(SIGN_IN_EMAIL_BUTTON_TAG)
        }
        steps.await("the account to go") { !AuthEmulator.accountExists(uid) }
    }

    /** A new user with one own list and the marker of a deletion that was cut short, signed in. */
    private fun signedInWithAnUnfinishedDeletion(): String {
        val email = "goes-on-${UUID.randomUUID()}@example.com"
        val uid = EmulatorAccounts.signUpVerified(email, PASSWORD)
        EmulatorRest.seedFields("users/$uid", mapOf("householdId" to null, "name" to "Alma Andersen"))
        val own = mapOf("kind" to "PLAIN", "name" to "Films", "createdBy" to uid, "sharedWith" to null)
        val counts = mapOf("schemaVersion" to 1, "itemCount" to 0, "haveCount" to 0)
        val times = mapOf("createdAt" to Date(), "updatedAt" to Date())
        EmulatorRest.seedFields("lists/goes-on-${UUID.randomUUID()}", own + counts + times)
        val signIn = FirebaseAuth.getInstance().signInWithEmailAndPassword(email, PASSWORD)
        Tasks.await(signIn, JourneySteps.TIMEOUT_MS, TimeUnit.MILLISECONDS)
        assertTrue("the marker is saved", runBlocking { marker.save(uid) })
        return uid
    }

    private companion object {
        const val PASSWORD = "correct-horse-battery"
    }
}
