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
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dk.bjarkebjarke.tally.domain.config.MinVersionStore
import dk.bjarkebjarke.tally.signin.SIGN_IN_EMAIL_BUTTON_TAG
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import javax.inject.Inject

/**
 * M2-55 (owner decision 7576375018 item 1, F12): the update screen on the device (START-01, wireframe 41). The config
 * doc `config/app` is written with the emulator's admin access before the activity starts, as the gate reads it at the
 * start; it is put back after every test (the suite is shared, F4) and so is the minimum the phone remembers.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class UpdateScreenTest {
    @get:Rule(order = 0)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    @Inject
    lateinit var minVersionStore: MinVersionStore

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
        runBlocking { minVersionStore.save(null) } // the minimum the phone remembers (a DataStore since M1-27.1)
    }

    @Test
    fun aMinimumAboveTheInstalledVersionShowsUpdateTheApp() {
        setMinimum(installed + 1)
        start()
        steps.awaitText(R.string.gate_update_title)
        steps.text(R.string.gate_update_button).assertExists()
        assertFalse("no sign-in behind the update screen", steps.hasTag(SIGN_IN_EMAIL_BUTTON_TAG))
        compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()
    }

    @Test
    fun aMinimumEqualToTheInstalledVersionStartsNormally() {
        setMinimum(installed)
        start()
        steps.awaitTag(SIGN_IN_EMAIL_BUTTON_TAG)
        // M2-45: sign-in shows before the minimum is read; assert once the fetched one is remembered.
        compose.waitUntil(READ_MS) { runBlocking { minVersionStore.last() } == installed }
        assertFalse(steps.has(R.string.gate_update_title))
    }

    private fun start() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    private fun setMinimum(code: Long) = EmulatorRest.seedFields("config/app", mapOf("minVersionCode" to code))

    private companion object {
        const val READ_MS = 10_000L
    }
}
