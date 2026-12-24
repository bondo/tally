package dk.bjarkebjarke.tally.processdeath

import android.content.Intent
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import dk.bjarkebjarke.tally.testing.android.pollUntil
import org.json.JSONObject
import org.junit.After
import org.junit.Test

/**
 * M2-213 (SYNC-02.7): a tick made offline is still unanswered when the app's process dies, and its item is removed
 * meanwhile. The next start, online again, says that it was not saved. The texts are those of values/strings.xml.
 */
class RefusedChangeAfterRestartTest {
    private val app = AppDriver()

    @After
    fun restoreDevice() {
        app.cleanUp()
        network(on = true)
    }

    @Test
    fun aTickRefusedAfterTheProcessDiedIsToldOfAtTheNextStart() {
        val owner = Seed.owner()
        val listId = Seed.list(owner, "PLAIN", LIST)
        val item = EmulatorRest.document("lists/$listId/items/${Seed.item(owner, listId, ITEM, null, null)}")
        app.launchFresh()
        app.signIn(owner)
        app.clickText(LIST)
        app.text(ITEM)
        network(on = false)
        app.text("Offline: changes are sent when you are online again")
        app.await(By.desc("I have it: $ITEM"), "the tick of $ITEM").click()
        app.text("1 of 1")
        app.killProcess()
        network(on = true)
        EmulatorRest.commitAsAdmin(JSONObject().put("delete", item), idempotent = true)
        // A new task, at the home, where the message shows; returnToTask would open the list again.
        app.shell("am force-stop ${AppDriver.PACKAGE}")
        startApp(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        app.text(LIST)
        val lost = By.text("Some changes could not be saved")
        checkNotNull(app.device.wait(Until.findObject(lost), LOST_MS)) { app.device.windowSummary() }
    }

    /** Wi-Fi and mobile data of the device; waits until the emulators answer again, or no longer do. */
    private fun network(on: Boolean) {
        val state = if (on) "enable" else "disable"
        listOf("wifi", "data").forEach { app.shell("svc $it $state") }
        val answer = { runCatching { EmulatorRest.requireRunning() }.isSuccess }
        checkNotNull(
            pollUntil(AppDriver.LAUNCH_MS, RealClock, answer) { it == on },
        ) { "the network did not turn $state" }
    }

    private companion object {
        const val LOST_MS = 45_000L // the check reads the server again after 10 s when it did not answer
        const val LIST = "Groceries"
        const val ITEM = "Milk"
    }
}
