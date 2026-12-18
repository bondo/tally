package dk.bjarkebjarke.tally.processdeath

import android.content.Context
import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import dk.bjarkebjarke.tally.testing.android.NodeLabel
import dk.bjarkebjarke.tally.testing.android.PollClock
import dk.bjarkebjarke.tally.testing.android.pollUntil
import dk.bjarkebjarke.tally.testing.android.summarizeLabels

/**
 * M2-64 (F13): drives the benchmark build of the app from this module's own process, so the app's process can die
 * while the test lives. Compose test tags are resource ids in that build (`testTagsAsResourceId`).
 */
class AppDriver {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    val device: UiDevice = UiDevice.getInstance(instrumentation)

    /** The app's process id, or null while it has none. */
    fun pid(): String? = shell("pidof $PACKAGE").trim().takeIf { it.isNotEmpty() }

    /** A first start: the app's data cleared, so it opens on the sign-in screen, and a clean device orientation. */
    fun launchFresh() {
        device.setOrientationNatural()
        shell("am force-stop $PACKAGE")
        shell("pm clear $PACKAGE")
        device.pressHome()
        val intent =
            checkNotNull(
                context.packageManager.getLaunchIntentForPackage(PACKAGE),
            ) { "$PACKAGE has no launcher activity" }
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        check(
            device.wait(Until.hasObject(By.pkg(PACKAGE).depth(0)), LAUNCH_MS),
        ) { "$PACKAGE did not come to the front" }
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

    private fun await(
        selector: BySelector,
        what: String,
    ): UiObject2 =
        device.wait(Until.findObject(selector), UI_MS)
            ?: error("No $what within $UI_MS ms; the screen showed: ${device.windowSummary()}")

    /** The system's own list of recent tasks, cut to the lines naming the app: is the task in Recents at all. */
    fun recentsTasks(): String =
        shell("dumpsys activity recents")
            .lines()
            .filter { it.contains(PACKAGE) }
            .joinToString(" | ") { it.trim() }
            .ifEmpty { "none names $PACKAGE" }
            .take(TASKS_MAX)

    fun shell(command: String): String = device.executeShellCommand(command)

    companion object {
        const val PACKAGE = "dk.bjarkebjarke.tally"
        const val APP_LABEL = "Tally"
        const val LAUNCH_MS = 20_000L
        private const val UI_MS = 15_000L
        private const val TASKS_MAX = 400
    }
}

/** What the app shows, for a failure message: every node's resource id and text. */
internal fun UiDevice.windowSummary(): String =
    findObjects(By.pkg(AppDriver.PACKAGE))
        .joinToString("; ") { "${it.resourceName}=${it.text}" }
        .ifEmpty { "nothing of ${AppDriver.PACKAGE}" }

/**
 * What is on top, for a failure message: the foreground package, then the labels it shows (#1061: short, because
 * `scripts/failing_tests.py` keeps 300 characters of a line, and the earlier resource-id list never got that far).
 */
internal fun UiDevice.screenSummary(): String =
    "$currentPackageName: " +
        summarizeLabels(
            findObjects(By.pkg(currentPackageName)).map { NodeLabel(it.contentDescription, it.text) },
            SUMMARY_MAX,
        )

// failing_tests.py keeps 300 characters of a line; the line starts with 118 characters before the labels (the exception
// name, "No Recents card for Tally; the device showed: ", the launcher package), so 170 leaves a margin (R1-01).
private const val SUMMARY_MAX = 170

private object RealClock : PollClock {
    override fun now() = System.currentTimeMillis()

    override fun pause() = Thread.sleep(POLL_MS)

    private const val POLL_MS = 250L
}
