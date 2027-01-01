package dk.bjarkebjarke.tally

import android.content.Context
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.core.content.pm.PackageInfoCompat
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dk.bjarkebjarke.tally.account.DELETE_ACCOUNT_NEXT_DAY_TAG
import dk.bjarkebjarke.tally.domain.account.DeletionMarker
import dk.bjarkebjarke.tally.domain.config.MinVersionStore
import dk.bjarkebjarke.tally.domain.list.DeletedEntries
import dk.bjarkebjarke.tally.domain.list.DeletedEntriesStore
import dk.bjarkebjarke.tally.domain.list.HistoryBudget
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
import java.time.Instant
import java.util.Date
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject

// trace: M2-369 START-01.1 START-01.6 AUTH-04.4
// trace: M3-13.3.1 AUTH-04.5

/**
 * M2-369: an unfinished account deletion on a version too old, on the emulator suite with the app's own update gate,
 * deletion marker and deletion. "Update the app" shows and the account and the marker stay; once the version is new
 * enough, the next start finishes the deletion. The user has just signed in, so a deletion that did start would go
 * through without asking, and the account would be gone by the time the update screen shows.
 * M3-13.3.1: one whose history takes days says so at each start, and closes the app.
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

    @Inject
    lateinit var deletedEntries: DeletedEntriesStore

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

    /** This phone has deleted all it may today, so the history of the own list waits; the list is flagged. */
    @Test
    fun aDeletionThatTakesDaysSaysSoAtEachStartAndItsButtonClosesTheApp() {
        val uid = signedInWithAnUnfinishedDeletion()
        val list = listWithAHistory(uid)
        requireVersion(installed)
        val today = HistoryBudget.dayOf(Instant.now())
        runBlocking { deletedEntries.save(DeletedEntries(today, HistoryBudget.WITH_ACCOUNT)) }
        repeat(2) {
            start()
            steps.awaitTag(DELETE_ACCOUNT_NEXT_DAY_TAG)
            compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()
            steps.text(R.string.delete_account_close_app).performClick()
            steps.await("the app to close") { scenario?.state == Lifecycle.State.DESTROYED }
        }
        assertEquals("the list is flagged", "true", AdminReads.field("lists/$list", "deleting"))
        assertTrue("the account stays", AuthEmulator.accountExists(uid))
        assertEquals("the marker stays", uid, runBlocking { marker.uid() })
    }

    /** [uid]'s own list, with one entry in its history. */
    private fun listWithAHistory(uid: String): String {
        val id = "takes-days-${UUID.randomUUID()}"
        val now = Date()
        EmulatorRest.seedFields(
            "lists/$id",
            mapOf(
                "kind" to "PLAIN",
                "name" to "Films",
                "createdBy" to uid,
                "sharedWith" to null,
                "schemaVersion" to 1,
                "createdAt" to now,
                "updatedAt" to now,
                "itemCount" to 0,
                "haveCount" to 0,
                "historyFrom" to now,
            ),
        )
        val log = "lists/$id/history/${"0".repeat(20)}"
        EmulatorRest.seedFields(log, mapOf("uid" to null, "since" to now, "until" to now))
        EmulatorRest.seedFields("$log/changes/${"0".repeat(20)}", mapOf("item" to "milk", "at" to now))
        return id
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
