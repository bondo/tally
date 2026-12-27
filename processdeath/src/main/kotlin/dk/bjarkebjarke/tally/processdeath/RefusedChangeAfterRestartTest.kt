package dk.bjarkebjarke.tally.processdeath

import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import org.json.JSONObject
import org.junit.After
import org.junit.Test

/**
 * M2-213 (SYNC-02.7): a tick made while Firestore is offline is still unanswered when the app's process dies, and its
 * item is removed meanwhile. The next start, online again, says that it was not saved. The texts are those of
 * values/strings.xml.
 */
class RefusedChangeAfterRestartTest {
    private val app = AppDriver()

    @After
    fun restoreDevice() {
        app.cleanUp()
    }

    @Test
    fun aTickRefusedAfterTheProcessDiedIsToldOfAtTheNextStart() {
        val owner = Seed.owner()
        val listId = Seed.list(owner, "PLAIN", LIST)
        val itemPath = "lists/$listId/items/${Seed.item(owner, listId, ITEM, null, null)}"
        app.launchFresh()
        app.signIn(owner)
        app.clickText(LIST)
        app.text(ITEM)
        firestoreOffline()
        app.await(By.desc("I have it: $ITEM"), "the tick of $ITEM").click()
        app.text("1 of 1")
        app.killProcess()
        val stored = checkNotNull(Seed.fields(itemPath)) { "$ITEM is not on the server" }
        check(!stored.getJSONObject("have").getBoolean("booleanValue")) { "the tick was answered before the kill" }
        EmulatorRest.commitAsAdmin(JSONObject().put("delete", EmulatorRest.document(itemPath)), idempotent = true)
        app.returnToTask()
        app.text("Add item") // back on the open list, which says it
        val lost = By.text("Some changes could not be saved")
        checkNotNull(app.device.wait(Until.findObject(lost), LOST_MS)) { app.device.windowSummary() }
    }

    /** Firestore of the running app goes offline; the device's network stays on (M2-360.3, #1651). */
    private fun firestoreOffline() {
        val answer = app.shell("am broadcast -n ${AppDriver.PACKAGE}/.FirestoreOfflineReceiver")
        check("result=-1" in answer) { "Firestore did not go offline: $answer" }
    }

    private companion object {
        const val LOST_MS = 45_000L // the check reads the server again after 10 s when it did not answer
        const val LIST = "Groceries"
        const val ITEM = "Milk"
    }
}
