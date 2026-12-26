package dk.bjarkebjarke.tally

import android.app.Activity
import android.app.Instrumentation.ActivityResult
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dk.bjarkebjarke.tally.home.HOME_TAG
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/**
 * M2-58 (owner decision 7576375018 item 1, F12): Account's Export lists (M2.md L17, OQ-38) on the emulator with two
 * users in one household. The system file picker's answer is stubbed with Espresso-Intents: a file Uri the test owns.
 * The JSON file has format tally-export, version 1, the user's own list and the list B shared, with their items; the
 * CSV has one row per item and one per empty list. Neither holds a uid or an email. A cancelled picker writes nothing
 * and says nothing;
 * offline the row says it needs a connection and no picker opens.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class ExportListsTest {
    @get:Rule(order = 0)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val steps =
        JourneySteps(compose, context) { intent ->
            compose.activityRule.scenario.onActivity {
                val view = intent.setClass(it, MainActivity::class.java)
                it.startActivity(view.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
            }
        }
    private val account = AccountSteps(compose, context, steps)
    private val emailA = "export-a-${UUID.randomUUID()}@example.com"
    private val emailB = "export-b-${UUID.randomUUID()}@example.com"
    private val files = mutableListOf<File>()

    /** P15: ATF checks run before every action. */
    @Before
    fun setUp() {
        compose.enableAccessibilityChecks()
        Intents.init()
    }

    @After
    fun tearDown() {
        Intents.release()
        setNetwork(true)
        files.forEach { it.delete() }
        FirebaseAuth.getInstance().signOut()
    }

    @Test
    fun theJsonAndCsvFilesHoldTheOwnAndTheSharedListsAndNoIdentity() {
        val link = aMakesTheHouseholdAndInvites()
        bJoinsAndSharesAList(link)
        account.signIn(emailA, PASSWORD)
        steps.createList(PLAIN, collection = false)
        steps.addItem(ITEM_PLAIN)
        steps.backToListsFromList()
        steps.awaitName(COLLECTION)

        val json = JSONObject(export(R.string.export_json, "export.json"))
        assertEquals("tally-export", json.getString("format"))
        assertEquals(1, json.getInt("version"))
        val lists = json.getJSONArray("lists")
        assertEquals(2, lists.length())
        val byName = (0 until lists.length()).map { lists.getJSONObject(it) }.associateBy { it.getString("name") }
        assertEquals(setOf(PLAIN, COLLECTION), byName.keys)
        assertEquals(false, byName.getValue(PLAIN).getBoolean("shared"))
        assertEquals(true, byName.getValue(COLLECTION).getBoolean("shared"))
        assertEquals(
            ITEM_PLAIN,
            byName
                .getValue(PLAIN)
                .getJSONArray("items")
                .getJSONObject(0)
                .getString("name"),
        )
        val shared = byName.getValue(COLLECTION).getJSONArray("items").getJSONObject(0)
        assertEquals(ITEM_COLLECTION, shared.getString("name"))
        assertEquals(RELEASE_YEAR, shared.getInt("releaseYear"))

        val csv = export(R.string.export_csv, "export.csv")
        // trace: M2-115
        assertTrue("The CSV starts with the UTF-8 marker", csv.startsWith("\uFEFF"))
        val rows = csv.removePrefix("\uFEFF").trimEnd().split("\r\n")
        assertEquals("list,type,item,have,releaseYear,reReleaseYear", rows.first())
        val expected = listOf("Groceries,plain,Oat milk,false,,", "Vinyl,collection,Kind of Blue,false,$RELEASE_YEAR,")
        assertEquals(expected.sorted(), rows.drop(1).sorted())

        // Negative: neither file names a user, by uid or by email.
        val identities = listOf(account.uidOf(emailA), account.uidOf(emailB), emailA, emailB)
        for (text in listOf(json.toString(), csv)) {
            identities.forEach { assertFalse("The file holds $it", text.contains(it)) }
        }

        aCancelledPickerWritesNothing()
        offlineTheRowNeedsAConnection()
    }

    private fun aMakesTheHouseholdAndInvites(): String {
        account.signUpVerified(emailA, PASSWORD, NAME_A)
        steps.createHousehold(HOUSEHOLD)
        val link = steps.inviteSomeone()
        steps.backToLists()
        steps.signOutFromAccount()
        return link
    }

    private fun bJoinsAndSharesAList(link: String) {
        account.signUpVerified(emailB, PASSWORD, NAME_B)
        steps.openInviteLink(link)
        steps.awaitText(R.string.join_confirm)
        steps.text(R.string.join_confirm).performClick()
        steps.awaitTag(HOME_TAG)
        steps.createList(COLLECTION, collection = true)
        steps.addItem(ITEM_COLLECTION, RELEASE_YEAR)
        steps.shareList()
        steps.backToListsFromList()
        steps.signOutFromAccount()
    }

    /** The export of [format] from Account, the picker answering with a new file; its text once saved. */
    private fun export(
        format: Int,
        fileName: String,
    ): String {
        val file = File(context.cacheDir, "${UUID.randomUUID()}-$fileName").also { files += it }
        stubPicker(Activity.RESULT_OK, Uri.fromFile(file))
        account.openAccount()
        steps.text(R.string.account_export).performScrollTo().performClick()
        steps.awaitText(R.string.export_title)
        checkScreen()
        account.dialogButton(format).performClick()
        steps.awaitText(R.string.export_saved)
        assertTrue(file.exists())
        account.snackbarGone(R.string.export_saved)
        account.closeAccount()
        return file.readText()
    }

    private fun aCancelledPickerWritesNothing() {
        val file = File(context.cacheDir, "${UUID.randomUUID()}-cancelled.json").also { files += it }
        val before = pickers()
        // The cancel still carries the file's Uri: the app must not write to it.
        stubPicker(Activity.RESULT_CANCELED, Uri.fromFile(file))
        account.openAccount()
        steps.text(R.string.account_export).performScrollTo().performClick()
        steps.awaitText(R.string.export_title)
        account.dialogButton(R.string.export_json).performClick()
        compose.waitUntil(JourneySteps.TIMEOUT_MS) { pickers() > before }
        compose.waitForIdle()
        assertFalse(file.exists())
        listOf(R.string.export_saved, R.string.export_failed, R.string.export_save_failed, R.string.needs_connection)
            .forEach { assertFalse("No message after a cancel", steps.has(it)) }
        account.closeAccount()
    }

    private fun offlineTheRowNeedsAConnection() {
        val before = pickers()
        setNetwork(false)
        try {
            account.openAccount()
            steps.text(R.string.account_export).performScrollTo().performClick()
            steps.awaitText(R.string.export_title)
            account.dialogButton(R.string.export_json).performClick()
            steps.awaitText(R.string.needs_connection)
            assertEquals("No picker opens offline", before, pickers())
        } finally {
            setNetwork(true)
        }
    }

    private fun stubPicker(
        resultCode: Int,
        uri: Uri?,
    ) {
        val data = uri?.let { Intent().setData(it) }
        Intents.intending(hasAction(Intent.ACTION_CREATE_DOCUMENT)).respondWith(ActivityResult(resultCode, data))
    }

    private fun pickers() = Intents.getIntents().count { it.action == Intent.ACTION_CREATE_DOCUMENT }

    /** Wi-Fi and mobile data on or off for the device; on waits until Android has validated the network again. */
    private fun setNetwork(on: Boolean) {
        val state = if (on) "enable" else "disable"
        listOf("svc wifi $state", "svc data $state").forEach { shell(it) }
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val deadline = System.currentTimeMillis() + JourneySteps.TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val capabilities = manager.getNetworkCapabilities(manager.activeNetwork)
            val validated = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
            if (validated == on) return
            Thread.sleep(POLL_MS)
        }
        throw AssertionError("The network did not turn ${if (on) "on" else "off"}")
    }

    private fun shell(command: String) {
        InstrumentationRegistry
            .getInstrumentation()
            .uiAutomation
            .executeShellCommand(command)
            .use { descriptor -> java.io.FileInputStream(descriptor.fileDescriptor).readBytes() }
    }

    /** Assertions run no accessibility check; only actions do, so run them on the whole screen. */
    private fun checkScreen() = compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()

    private companion object {
        const val PASSWORD = "correct-horse-battery"
        const val NAME_A = "Alma Andersen"
        const val NAME_B = "Bo Berg"
        const val HOUSEHOLD = "Andersen Home"
        const val COLLECTION = "Vinyl"
        const val PLAIN = "Groceries"
        const val ITEM_COLLECTION = "Kind of Blue"
        const val ITEM_PLAIN = "Oat milk"
        const val RELEASE_YEAR = 1959
        const val POLL_MS = 250L
    }
}
