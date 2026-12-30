package dk.bjarkebjarke.tally.processdeath

import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import dk.bjarkebjarke.tally.testing.android.logcatSince
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * M2-302.1 (#1567): clearing the data of an app that was stopped in front must leave no kill pending. `pm clear`
 * removes the app's task, and while the system still holds the old activity for its close animation, it waits one
 * second for that activity to report its destroy. Then it kills the package's processes, among them one the next
 * launch is only just starting, so the app never comes to the front. A launch meets that moment about once in two
 * hundred, so the test reads the system's own line about the kill instead. A close animation of ten times the length
 * keeps the old activity there every time.
 */
class LaunchOverClosingAppTest {
    private val app = AppDriver()
    private lateinit var scale: String

    @Before
    fun slowTheTransitions() {
        // Read first: the clean-up runs also when the next line fails.
        scale = app.shell("settings get global $SCALE").trim()
        EmulatorRest.requireRunning()
        app.shell("settings put global $SCALE $SLOW")
    }

    @After
    fun restoreDevice() {
        // "null" is what `get` says for a setting that was never set.
        app.shell(if (scale == "null") "settings delete global $SCALE" else "settings put global $SCALE $scale")
        app.cleanUp()
    }

    @Test
    fun clearingTheDataOfTheAppInFrontLeavesNoKillPending() {
        app.launchFresh()
        app.tag(SIGN_IN_EMAIL_BUTTON_TAG) // the activity is drawn, not only its starting window
        val started = System.currentTimeMillis()
        app.clearData()
        Thread.sleep(AFTER_THE_KILL_MS)
        val log = app.shell(logcatSince(started)).lines().filter { AppDriver.PACKAGE in it }
        // The log was read: the system names the package when it stops it.
        assertTrue("no line about stopping ${AppDriver.PACKAGE}: $log", log.any { "Force stopping" in it })
        assertEquals(emptyList<String>(), log.filter { "Destroy timeout of remove-task" in it })
    }

    private companion object {
        const val SIGN_IN_EMAIL_BUTTON_TAG = "signin_email_button"
        const val SCALE = "transition_animation_scale"
        const val SLOW = 10
        const val AFTER_THE_KILL_MS = 2_000L // the system kills after one second
    }
}
