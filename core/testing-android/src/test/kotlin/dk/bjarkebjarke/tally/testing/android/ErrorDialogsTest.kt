package dk.bjarkebjarke.tally.testing.android

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// trace: M2-306.1
class ErrorDialogsTest {
    private val own = "dk.bjarkebjarke.tally"
    private val launcher = "com.google.android.apps.nexuslauncher"
    private val app = "  mCurrentFocus=Window{89b u0 $own/androidx.activity.ComponentActivity}\n"

    private fun dialog(
        name: String,
        kind: String = "Application Not Responding",
    ) = "  mCurrentFocus=Window{ee2f9bd u0 $kind: $name}\n  mFocusedApp=ActivityRecord{2 u0 $own/x t9}\n"

    /** The device shows [windows] in turn, one more after each force-stop; the calls are recorded. */
    private class Device(
        private vararg val windows: String,
    ) : PollClock {
        val stops = mutableListOf<String>()
        var time = 0L

        fun shell(command: String): String {
            if (command == WINDOW_DUMP_COMMAND) return windows[minOf(stops.size, windows.lastIndex)]
            stops += command
            return ""
        }

        override fun now() = time

        override fun pause() {
            time += 100
        }
    }

    private fun close(device: Device) = closeErrorDialogs(device::shell, own, device)

    @Test
    fun stopsTheProcessWhoseNotRespondingDialogHoldsTheFocus() {
        val device = Device(dialog(launcher), app)
        assertEquals(setOf(launcher), close(device))
        assertEquals(listOf("am force-stop $launcher"), device.stops)
    }

    @Test
    fun closesACrashDialogToo() {
        val device = Device(dialog(launcher, "Application Error"), app)
        close(device)
        assertEquals(listOf("am force-stop $launcher"), device.stops)
    }

    @Test
    fun closesOneDialogAfterTheOther() {
        val device = Device(dialog(launcher), dialog("com.android.vending"), app)
        close(device)
        assertEquals(listOf("am force-stop $launcher", "am force-stop com.android.vending"), device.stops)
    }

    // Between two dialogs no window may hold the focus for a moment.
    @Test
    fun aMomentWithoutFocusAfterAStopDoesNotEndTheWait() {
        val windows = ArrayDeque(listOf(dialog(launcher), "  mCurrentFocus=null\n", dialog("com.android.vending"), app))
        val stops = mutableListOf<String>()
        val device = Device()
        closeErrorDialogs(
            { command ->
                if (command == WINDOW_DUMP_COMMAND) {
                    if (windows.size > 1) windows.removeFirst() else windows.first()
                } else {
                    stops += command
                    ""
                }
            },
            own,
            device,
        )
        assertEquals(listOf("am force-stop $launcher", "am force-stop com.android.vending"), stops)
    }

    @Test
    fun aSecondaryProcessStopsItsPackage() {
        val device = Device(dialog("com.google.android.gms:persistent"), app)
        close(device)
        assertEquals(listOf("am force-stop com.google.android.gms"), device.stops)
    }

    @Test
    fun leavesAWindowThatIsNoErrorDialog() {
        val device = Device(app)
        close(device)
        assertEquals(emptyList<String>(), device.stops)
        assertEquals(0L, device.time)
    }

    @Test
    fun aDialogThatDoesNotHoldTheFocusIsLeft() {
        val device = Device("  Window #3 Window{1 u0 Application Not Responding: $launcher}:\n$app")
        close(device)
        assertEquals(emptyList<String>(), device.stops)
    }

    // Stopping the app under test would stop the tests, and its own not-responding dialog is a real failure.
    @Test
    fun neverStopsTheAppUnderTestOrItsTestPackage() {
        listOf(own, "$own.test", "$own:other").forEach { name ->
            val device = Device(dialog(name))
            close(device)
            assertEquals(emptyList<String>(), device.stops, name)
        }
    }

    @Test
    fun aNameThatOnlyBeginsLikeOursIsStopped() {
        val device = Device(dialog("${own}other"), app)
        close(device)
        assertEquals(listOf("am force-stop ${own}other"), device.stops)
    }

    @Test
    fun leavesTheSystemProcessWhichIsNoPackage() {
        val device = Device(dialog("system"))
        close(device)
        assertEquals(emptyList<String>(), device.stops)
    }

    // The window goes a moment after the process: waited for, and the process is stopped once.
    @Test
    fun waitsForTheDialogToGoAndGivesUpWhenItStays() {
        val device = Device(dialog(launcher))
        close(device)
        assertEquals(listOf("am force-stop $launcher"), device.stops)
        assertEquals(5_000L, device.time)
    }
}
