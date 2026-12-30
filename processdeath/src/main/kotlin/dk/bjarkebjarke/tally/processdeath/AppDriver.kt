package dk.bjarkebjarke.tally.processdeath

import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import dk.bjarkebjarke.tally.testing.android.LaunchState
import dk.bjarkebjarke.tally.testing.android.NodeLabel
import dk.bjarkebjarke.tally.testing.android.PollClock
import dk.bjarkebjarke.tally.testing.android.activityRecords
import dk.bjarkebjarke.tally.testing.android.launchFailureMessage
import dk.bjarkebjarke.tally.testing.android.logcatSince
import dk.bjarkebjarke.tally.testing.android.pollUntil
import dk.bjarkebjarke.tally.testing.android.readFresh
import dk.bjarkebjarke.tally.testing.android.stopAndClear
import dk.bjarkebjarke.tally.testing.android.summarizeFront
import dk.bjarkebjarke.tally.testing.android.summarizeRecentsTasks
import dk.bjarkebjarke.tally.testing.android.summarizeScreen
import dk.bjarkebjarke.tally.testing.android.summarizeSystemLog

/**
 * M2-64 (F13): drives the benchmark build of the app from this module's own process, so the app's process can die
 * while the test lives. Compose test tags are resource ids in that build (`testTagsAsResourceId`).
 */
class AppDriver {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    val device: UiDevice = UiDevice.getInstance(instrumentation)

    /** The app's process id, or null while it has none. */
    fun pid(): String? = shell("pidof $PACKAGE").trim().takeIf { it.isNotEmpty() }

    /** A first start: the app's data cleared, so it opens on the sign-in screen, and a clean device orientation. */
    fun launchFresh() {
        device.setOrientationNatural()
        clearData()
        device.pressHome()
        val started = System.currentTimeMillis()
        startApp(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        check(device.wait(Until.hasObject(By.pkg(PACKAGE).depth(0)), LAUNCH_MS)) { launchFailure(started) }
    }

    fun tag(tag: String): UiObject2 = await(By.res(tag), "the node tagged $tag")

    fun click(tag: String) = tag(tag).click()

    fun clickText(text: String) = await(By.text(text), "the text \"$text\"").click()

    fun type(
        tag: String,
        text: String,
    ) {
        tag(tag).text = text
        // #1057: setting the text returns before the screen shows it; read the field again until it does.
        val shown =
            pollUntil(UI_MS, RealClock, { runCatching { device.findObject(By.res(tag))?.text?.length }.getOrNull() }) {
                it == text.length
            }
        checkNotNull(shown) { "$tag did not show the ${text.length} typed characters within $UI_MS ms" }
    }

    /** The text of a field as the screen shows it; a password field shows bullets, one per character. */
    fun textOf(tag: String): String = tag(tag).text.orEmpty()

    fun cleanUp() {
        device.setOrientationNatural()
        device.unfreezeRotation()
        shell("am force-stop $PACKAGE")
    }

    fun await(
        selector: BySelector,
        what: String,
    ): UiObject2 =
        device.wait(Until.findObject(selector), UI_MS)
            ?: error("No $what within $UI_MS ms; the screen showed: ${device.windowSummary()}")

    /** The system's own list of recent tasks, cut to the lines naming the app: is the task in Recents at all. */
    fun recentsTasks(): String = summarizeRecentsTasks(shell("dumpsys activity recents"), PACKAGE, TASKS_MAX)

    fun shell(command: String): String = device.executeShellCommand(command)

    companion object {
        const val PACKAGE = "dk.bjarkebjarke.tally"
        const val LAUNCH_MS = 20_000L
        const val UI_MS = 15_000L
        private const val TASKS_MAX = 250
    }
}

/** Stops the app and clears its data, once the system holds no activity of it (#1567: [stopAndClear]). */
internal fun AppDriver.clearData() {
    val left =
        stopAndClear(
            AppDriver.UI_MS,
            RealClock,
            stop = { shell("am force-stop ${AppDriver.PACKAGE}") },
            activities = { activityRecords(shell("dumpsys activity activities"), AppDriver.PACKAGE) },
            clear = { shell("pm clear ${AppDriver.PACKAGE}") },
        )
    check(left.isEmpty()) { "${AppDriver.PACKAGE} still had activities ${AppDriver.UI_MS} ms after force-stop: $left" }
}

/** M2-302 (#1567): what was in front instead, and what the system logged about the start. */
private fun AppDriver.launchFailure(started: Long): String {
    val front = summarizeFront(shell("dumpsys activity activities"), shell("dumpsys window"))
    val log = shell(logcatSince(started))
    val state =
        LaunchState(
            front = front,
            pid = pid(),
            tasks = recentsTasks(),
            log = summarizeSystemLog(log, AppDriver.PACKAGE, LAUNCH_LOG_MAX),
            screen = device.screenSummary(),
            fullLog = log.trim(),
        )
    return launchFailureMessage(AppDriver.PACKAGE, AppDriver.LAUNCH_MS, state)
}

/** The launcher's own intent for the app, with [flags]. */
internal fun startApp(flags: Int) {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val intent =
        checkNotNull(
            context.packageManager.getLaunchIntentForPackage(AppDriver.PACKAGE),
        ) { "${AppDriver.PACKAGE} has no launcher activity" }
    context.startActivity(intent.addFlags(flags))
}

/** What the app shows, for a failure message: every node's resource id and text. */
internal fun UiDevice.windowSummary(): String =
    findObjects(By.pkg(AppDriver.PACKAGE))
        .joinToString("; ") { "${it.resourceName}=${it.text}" }
        .ifEmpty { "nothing of ${AppDriver.PACKAGE}" }

/** What is on top, for a failure message. */
internal fun UiDevice.screenSummary(): String = summarizeScreen(currentPackageName, ::screenLabels, SUMMARY_MAX)

/** The labels of the package [pkg]; read again when a node goes stale while the screen redraws (M2-102.1). */
private fun UiDevice.screenLabels(pkg: String): List<NodeLabel> =
    readFresh({ it is StaleObjectException }) {
        findObjects(By.pkg(pkg)).map { NodeLabel(it.contentDescription, it.text) }
    }

// failing_tests.py keeps 5 lines of a message, 300 characters each. The screen labels have a line of their own
// (Lifecycle.kt) that starts with about 60 characters (its name, the foreground package); 170 leaves a margin.
private const val SUMMARY_MAX = 170
private const val LAUNCH_LOG_MAX = 270

internal object RealClock : PollClock {
    override fun now() = System.currentTimeMillis()

    override fun pause() = Thread.sleep(POLL_MS)

    private const val POLL_MS = 250L
}
