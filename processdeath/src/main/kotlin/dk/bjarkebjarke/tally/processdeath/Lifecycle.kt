package dk.bjarkebjarke.tally.processdeath

import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until

private const val KILL_MS = 10_000L
private const val POLL_MS = 250L

/** Landscape, then back to portrait: the activity is destroyed and recreated each time. */
fun AppDriver.rotateAndBack() {
    device.setOrientationLeft()
    device.waitForIdle()
    device.setOrientationNatural()
    device.waitForIdle()
}

/**
 * The system's background kill: Home, then `am kill`, which ends the process of a package that is not in the
 * foreground and leaves its task in Recents. Fails when the process is still alive afterwards.
 */
fun AppDriver.killProcess() {
    val before = checkNotNull(pid()) { "${AppDriver.PACKAGE} has no process to kill" }
    device.pressHome()
    device.wait(Until.gone(By.pkg(AppDriver.PACKAGE).depth(0)), AppDriver.LAUNCH_MS)
    shell("am kill ${AppDriver.PACKAGE}")
    val deadline = System.currentTimeMillis() + KILL_MS
    while (pid() == before && System.currentTimeMillis() < deadline) Thread.sleep(POLL_MS)
    check(pid() != before) { "${AppDriver.PACKAGE} (pid $before) survived am kill" }
}

/** Back to the app through Recents, as a user does; the system starts a new process and restores the activity. */
fun AppDriver.returnThroughRecents() {
    device.pressRecentApps()
    val card =
        device.wait(Until.findObject(By.descContains(AppDriver.APP_LABEL)), AppDriver.LAUNCH_MS)
            ?: error("No Recents card for ${AppDriver.APP_LABEL}; the screen showed: ${device.windowSummary()}")
    card.click()
    check(
        device.wait(Until.hasObject(By.pkg(AppDriver.PACKAGE).depth(0)), AppDriver.LAUNCH_MS),
    ) { "${AppDriver.PACKAGE} did not come back from Recents" }
}
