package dk.bjarkebjarke.tally

import android.content.Context
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.core.content.pm.PackageInfoCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dk.bjarkebjarke.tally.domain.account.DeletionMarker
import dk.bjarkebjarke.tally.domain.config.MinVersionStore
import dk.bjarkebjarke.tally.signin.SIGN_IN_EMAIL_BUTTON_TAG
import dk.bjarkebjarke.tally.testing.android.AuthEmulator
import dk.bjarkebjarke.tally.testing.android.EmulatorAccounts
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject

// trace: M2-369 START-01.1 START-01.6 AUTH-04.4

/**
 * M2-369: an unfinished account deletion on a version too old, on the emulator suite with the app's own update gate,
 * deletion marker and deletion. "Update the app" shows and the account and the marker stay; once the version is new
 * enough, the next start finishes the deletion. The user has just signed in, so a deletion that did start would go
 * through without asking, and the account would be gone by the time the update screen shows.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class UpdateBeforeDeletionTest {
    @get:Rule(order = 0)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    @Inject
    lateinit var minVersionStore: MinVersionStore

    @Inject
    lateinit var marker: DeletionMarker

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val steps = JourneySteps(compose, context) { }
    private var scenario: ActivityScenario<MainActivity>? = null

    private val installed: Long
        get() = PackageInfoCompat.getLongVersionCode(context.packageManager.getPackageInfo(context.packageName, 0))

    /** P15: ATF checks run before every action. */
    @Before
    fun setUp() {
        compose.enableAccessibilityChecks()
        FirebaseAuth.getInstance().signOut()
    }

    @After
    fun tearDown() {
        scenario?.close()
        setMinimum(0L)
        runBlocking {
            minVersionStore.save(null)
            marker.delete()
        }
        FirebaseAuth.getInstance().signOut()
    }

    @Test
    fun updateTheAppComesBeforeAnUnfinishedDeletionWhichGoesOnAfterTheUpdate() {
        val uid = signedInWithAnUnfinishedDeletion()
        requireVersion(installed + 1)
        start()
        steps.awaitText(R.string.gate_update_title)
        assertFalse("no password prompt", steps.has(R.string.delete_account_password_note))
        assertFalse("no retry of the deletion", steps.has(R.string.delete_account_try_again))
        assertTrue("the account stays", AuthEmulator.accountExists(uid))
        assertEquals("the marker stays", uid, runBlocking { marker.uid() })
        compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()

        scenario?.close()
        requireVersion(installed)
        start()
        steps.awaitTag(SIGN_IN_EMAIL_BUTTON_TAG)
        compose.waitUntil(JourneySteps.TIMEOUT_MS) { !AuthEmulator.accountExists(uid) }
    }

    private fun signedInWithAnUnfinishedDeletion(): String {
        val email = "update-deletion-${UUID.randomUUID()}@example.com"
        val uid = EmulatorAccounts.signUpVerified(email, PASSWORD)
        // The doc as the app makes it: without the householdId field the rules refuse its delete.
        EmulatorRest.seedFields("users/$uid", mapOf("householdId" to null, "name" to "Alma Andersen"))
        Tasks.await(
            FirebaseAuth.getInstance().signInWithEmailAndPassword(email, PASSWORD),
            JourneySteps.TIMEOUT_MS,
            TimeUnit.MILLISECONDS,
        )
        assertTrue("the marker is saved", runBlocking { marker.save(uid) })
        return uid
    }

    private fun start() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    /** The live minimum and the one the phone remembers, which the gate answers with first (M2-45). */
    private fun requireVersion(code: Long) {
        setMinimum(code)
        runBlocking { minVersionStore.save(code) }
    }

    private fun setMinimum(code: Long) = EmulatorRest.seedFields("config/app", mapOf("minVersionCode" to code))

    private companion object {
        const val PASSWORD = "correct-horse-battery"
    }
}
