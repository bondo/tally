package dk.bjarkebjarke.tally.processdeath

import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import org.junit.After
import org.junit.Before
import org.junit.Test

// trace: M2-302.1

/**
 * #1567: a launch right after the app was stopped in front. The system then still holds the old activity for its close
 * animation, `pm clear` removes that task, and a second later the system kills every process of the app, the new one
 * too. A close animation of ten times the length makes the launch meet the old activity every time.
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
    fun aFreshLaunchOverTheAppInFrontStays() {
        app.launchFresh()
        app.launchFresh()
        // The kill comes one second after `pm clear`, so the launch can have been seen in front before it.
        Thread.sleep(AFTER_THE_KILL_MS)
        checkNotNull(app.pid()) { "${AppDriver.PACKAGE} was killed after it came to the front" }
    }

    private companion object {
        const val SCALE = "transition_animation_scale"
        const val SLOW = 10
        const val AFTER_THE_KILL_MS = 2_000L
    }
}
