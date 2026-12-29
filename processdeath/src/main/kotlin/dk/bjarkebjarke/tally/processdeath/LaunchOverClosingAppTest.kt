package dk.bjarkebjarke.tally.processdeath

import android.content.Intent
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * M2-302.1 (#1567): a start right after the data of an app that was stopped in front is cleared. The system then still
 * holds the old activity for its close animation, `pm clear` removes that task, and a second later the system kills
 * every process of the app, the new one too. A close animation of ten times the length keeps the old activity there,
 * and the start right after the clearing comes before that second is over.
 */
class LaunchOverClosingAppTest {
    private val app = AppDriver()
    private lateinit var scale: String

    @Before
    fun slowTheTransitions() {
        EmulatorRest.requireRunning()
        scale = app.shell("settings get global $SCALE").trim()
        app.shell("settings put global $SCALE $SLOW")
    }

    @After
    fun restoreDevice() {
        // "null" is what `get` says for a setting that was never set.
        app.shell(if (scale == "null") "settings delete global $SCALE" else "settings put global $SCALE $scale")
        app.cleanUp()
    }

    @Test
    fun aStartRightAfterTheDataIsClearedStays() {
        app.launchFresh()
        app.tag(SIGN_IN_EMAIL_BUTTON_TAG) // the activity is drawn, not only its starting window
        app.clearData()
        // No Home in between: it waits for the screen to settle, which can take the second the kill needs.
        startApp(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        check(app.device.wait(Until.hasObject(By.pkg(AppDriver.PACKAGE).depth(0)), AppDriver.LAUNCH_MS)) {
            "${AppDriver.PACKAGE} did not come to the front; process: ${app.pid()}"
        }
        val pid = app.pid()
        // The kill comes one second after `pm clear`, so the start can have been seen in front before it.
        Thread.sleep(AFTER_THE_KILL_MS)
        assertEquals("${AppDriver.PACKAGE} was killed after it came to the front", pid, app.pid())
    }

    private companion object {
        const val SIGN_IN_EMAIL_BUTTON_TAG = "signin_email_button"
        const val SCALE = "transition_animation_scale"
        const val SLOW = 10
        const val AFTER_THE_KILL_MS = 2_000L
    }
}
