package dk.bjarkebjarke.tally.account

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.pm.ProviderInfo
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.export.Export
import dk.bjarkebjarke.tally.domain.export.ExportRead
import dk.bjarkebjarke.tally.domain.export.ExportedList
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.domain.session.SignOut
import dk.bjarkebjarke.tally.testing.FakeAccountProfiles
import dk.bjarkebjarke.tally.testing.FakeAuthentication
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeCrashReports
import dk.bjarkebjarke.tally.testing.FakeExportSource
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import dk.bjarkebjarke.tally.testing.FakeLocalUserData
import dk.bjarkebjarke.tally.testing.FakeProfileRepository
import dk.bjarkebjarke.tally.testing.FakeSessionState
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.time.Instant

// trace: M2-28

/** M2-28 R1-01 to R1-03: the route's picker wiring: the ready file, CREATE_DOCUMENT, the stream, a new composition. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class ExportPickerRouteTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val folder = TemporaryFolder()

    private val at = Instant.parse("2026-12-12T08:00:00Z")
    private val list = TallyList("l1", ListKind.PLAIN, "Films", "u1", null, at, at, 1, 0)
    private val item = ListItem("i1", "Alien", false, null, null, "u1", at, at, "u1")
    private val read = listOf(ExportedList(list, listOf(item)))
    private val connectivity = FakeConnectivity()
    private val account =
        AccountViewModel(
            FakeAccountProfiles(AccountProfile("Sam Jensen", "sam@example.com")),
            FakeCrashReports(),
            SignOut(
                connectivity,
                FakeLocalUserData(),
                FakeAuthentication(),
                FakeGoogleCredentials(),
                CoroutineScope(SupervisorJob()),
            ),
            idleDeleteAccount(connectivity),
            FakeSessionState(),
        )
    private val source = FakeExportSource(ExportRead.Lists(read))
    private val session = FakeSessionState(signedIn = true)
    private val export = idleExportViewModel(connectivity, source, session)
    private var shown by mutableStateOf(true)
    private val uri = Uri.parse("content://tally.test/export")

    private fun show() =
        compose.setContent {
            TallyTheme(false) {
                if (shown) {
                    AccountRoute(
                        account,
                        YourNameViewModel(FakeProfileRepository(), connectivity, SavedStateHandle()),
                        idleDeleteAccountViewModel(connectivity),
                        export,
                        {},
                        {},
                        {},
                        {},
                        {},
                    )
                }
            }
        }

    private fun chooseCsv() {
        show()
        compose.onNodeWithText("Export lists").performScrollTo().performClick()
        compose.onNodeWithText("CSV (spreadsheet)").performClick()
        compose.waitForIdle()
    }

    private fun picker(): Intent = shadowOf(compose.activity).nextStartedActivityForResult.intent

    @Test
    fun aReadyFileOpensTheDocumentPickerWithItsTypeAndName() {
        chooseCsv()
        val intent = picker()
        intent.action shouldBe Intent.ACTION_CREATE_DOCUMENT
        intent.type shouldBe "text/csv"
        intent.getStringExtra(Intent.EXTRA_TITLE) shouldBe "tally-export.csv"
    }

    @Test
    fun aChosenPlaceGetsTheFileAndSaysSo() {
        val out = ByteArrayOutputStream()
        val application = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(application.contentResolver).registerOutputStream(uri, out)
        chooseCsv()
        val request = shadowOf(compose.activity).nextStartedActivityForResult
        shadowOf(compose.activity).receiveResult(request.intent, Activity.RESULT_OK, Intent().setData(uri))
        compose.waitForIdle()
        out.toString(Charsets.UTF_8) shouldBe Export.toCsv(read)
        compose.onNodeWithText("Lists exported").assertIsDisplayed()
    }

    // trace: M2-115

    /** M2-115 (D-02): the route itself empties the chosen file, here one that already holds a longer export. */
    @Test
    fun aChosenPlaceWithALongerOlderFileHoldsOnlyTheNewExport() {
        val file = folder.newFile().apply { writeText("an older and longer export\n".repeat(100)) }
        val provider =
            Robolectric
                .buildContentProvider(OneFileProvider::class.java)
                .create(ProviderInfo().apply { authority = "tally.test.files" })
                .get()
        provider.file = file
        chooseCsv()
        val request = shadowOf(compose.activity).nextStartedActivityForResult
        val chosen = Uri.parse("content://tally.test.files/tally-export.csv")
        shadowOf(compose.activity).receiveResult(request.intent, Activity.RESULT_OK, Intent().setData(chosen))
        compose.waitForIdle()
        file.readText() shouldBe Export.toCsv(read)
    }

    @Test
    fun aCancelledPickerWritesNothingAndSaysNothing() {
        val out = ByteArrayOutputStream()
        val application = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(application.contentResolver).registerOutputStream(uri, out)
        chooseCsv()
        val request = shadowOf(compose.activity).nextStartedActivityForResult
        shadowOf(compose.activity).receiveResult(request.intent, Activity.RESULT_CANCELED, Intent())
        compose.waitForIdle()
        out.size() shouldBe 0
        compose.onNodeWithText("Lists exported").assertDoesNotExist()
        compose.onNodeWithText("Could not save the file").assertDoesNotExist()
    }

    /** R1-01: a new composition (as after the activity is recreated) with the picker open does not open it again. */
    @Test
    fun aNewCompositionDoesNotOpenThePickerAgain() {
        chooseCsv()
        picker()
        shown = false
        compose.waitForIdle()
        shown = true
        compose.waitForIdle()
        shadowOf(compose.activity).nextStartedActivityForResult shouldBe null
    }

    // trace: M2-180.3

    /** M2-180.3: after a sign-out during the read, the next sign-in gets no picker and no message. */
    @Test
    fun aReadThatEndsAfterASignOutOpensNoPickerAndSaysNothing() {
        val gate = CompletableDeferred<Unit>()
        source.gate = gate
        chooseCsv()
        session.signedIn = false
        shown = false
        compose.waitForIdle()
        session.signedIn = true
        gate.complete(Unit)
        shown = true
        compose.waitForIdle()
        shadowOf(compose.activity).nextStartedActivityForResult shouldBe null
        compose.onNodeWithText("Lists exported").assertDoesNotExist()
        compose.onNodeWithText("Could not save the file").assertDoesNotExist()
    }

    /** M2-180.3 (ADR 0005): leaving Account without a sign-out keeps the export; the next visit gets the picker. */
    @Test
    fun aReadThatEndsWhileAccountIsLeftOpensThePickerAtTheNextVisit() {
        val gate = CompletableDeferred<Unit>()
        source.gate = gate
        chooseCsv()
        shown = false
        compose.waitForIdle()
        gate.complete(Unit)
        shown = true
        compose.waitForIdle()
        picker().action shouldBe Intent.ACTION_CREATE_DOCUMENT
    }

    /** R1-02: no app handles CREATE_DOCUMENT: the screen stays and says the file could not be saved. */
    @Test
    fun noAppForThePickerSaysSaveFailed() {
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).checkActivities(true)
        chooseCsv()
        compose.onNodeWithText("Could not save the file").assertIsDisplayed()
    }
}
