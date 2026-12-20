package dk.bjarkebjarke.tally.processdeath

import android.util.Log
import androidx.test.uiautomator.By
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.Until
import dk.bjarkebjarke.tally.testing.android.NodeLabel
import dk.bjarkebjarke.tally.testing.android.ReturnStep
import dk.bjarkebjarke.tally.testing.android.actOnFresh
import dk.bjarkebjarke.tally.testing.android.recentsFailureMessage
import dk.bjarkebjarke.tally.testing.android.returnByFirstStep
import dk.bjarkebjarke.tally.testing.android.showsHomeScreen

private const val TAG = "M2-102"
private const val KILL_MS = 10_000L
private const val POLL_MS = 250L
private const val CARD_MS = 6_000L
private const val OPEN_RECENTS_TRIES = 3
private val CARD = By.descContains(AppDriver.APP_LABEL)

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

/**
 * Back to the app through Recents, as a user does; the system starts a new process and restores the activity.
 * M2-102 (#1061, ui logs of #1069 and #1072): on the first Recents of a run the launcher can show only its "Select"
 * tip, with no card carrying the app's label. The card is then tapped where the focused one sits (the middle of the
 * screen); when that does not bring the app back either, the failure carries the system's own list of recent tasks.
 */
fun AppDriver.returnThroughRecents() {
    openRecents()
    val before = device.screenSummary()
    val outcome =
        returnByFirstStep(
            listOf(
                ReturnStep("click the Recents card") {
                    // #1052: the card is found again if the object goes stale while the screen settles.
                    actOnFresh(
                        find = { device.findObject(CARD) },
                        act = { it.click() },
                        isStale = { it is StaleObjectException },
                    ) != null && appCameBack()
                },
                ReturnStep("tap the focused card") {
                    device.click(device.displayWidth / 2, device.displayHeight / 2)
                    appCameBack()
                },
            ),
        )
    // R1-03: a run log shows when the first step was not enough.
    if (outcome.failures.isNotEmpty()) Log.i(TAG, "Recents return by ${outcome.winner} after ${outcome.failures}")
    // One line each: failing_tests.py keeps 5 lines of a message and cuts each at 300 characters (R1-01).
    checkNotNull(outcome.winner) {
        recentsFailureMessage(AppDriver.PACKAGE, outcome.failures, recentsTasks(), before, device.screenSummary())
    }
}

private fun AppDriver.onHomeScreen(): Boolean =
    showsHomeScreen(
        device.findObjects(By.pkg(device.currentPackageName)).map { NodeLabel(it.contentDescription, it.text) },
    )

private fun AppDriver.appCameBack(): Boolean =
    device.wait(Until.hasObject(By.pkg(AppDriver.PACKAGE).depth(0)), AppDriver.LAUNCH_MS)

/**
 * Opens Recents and waits for the app's card. When no card shows (a press the launcher dropped while it was still
 * settling after the kill), Home first closes whatever is open, so the next press cannot toggle Recents shut again.
 */
private fun AppDriver.openRecents() {
    repeat(OPEN_RECENTS_TRIES) { attempt ->
        device.pressRecentApps()
        // M2-102.1 (#1061): the app's label also shows on Home (icon, predicted app), so a card there is no card.
        if (device.wait(Until.hasObject(CARD), CARD_MS) && !onHomeScreen()) return
        // Not after the last try: the failure message then shows the Recents screen that lacked the card (R2-01).
        if (attempt < OPEN_RECENTS_TRIES - 1) {
            device.pressHome()
            device.waitForIdle()
        }
    }
}
