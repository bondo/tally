package dk.bjarkebjarke.tally.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import dk.bjarkebjarke.tally.testing.android.EmulatorAccounts
import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.TimeUnit

// trace: M2-120.3

/** The administrator's account and read helpers of :core:testing-android, against the emulators. */
@RunWith(AndroidJUnit4::class)
class AdminHelpersEmulatorTest {
    private lateinit var app: FirebaseApp
    private val collection = "adminHelpers-${UUID.randomUUID()}"

    @Before
    fun setUp() {
        EmulatorRest.requireRunning()
        app = FirebaseEmulator.app(InstrumentationRegistry.getInstrumentation().targetContext)
    }

    @After
    fun tearDown() {
        if (::app.isInitialized) FirebaseAuth.getInstance(app).signOut()
        val names = EmulatorAdminReads.ids(collection).map { EmulatorRest.document("$collection/$it") }
        if (names.isEmpty()) return
        val deletes = names.map { JSONObject().put("delete", it) }
        EmulatorRest.commitAsAdmin(*deletes.toTypedArray(), idempotent = true)
    }

    @Test
    fun aSignedUpAccountIsVerifiedAndSignsInUnderTheAnsweredUid() {
        val email = "helper-${UUID.randomUUID()}@example.com"

        val uid = EmulatorAccounts.signUpVerified(email, PASSWORD)

        val auth = FirebaseAuth.getInstance(app)
        val user = Tasks.await(auth.signInWithEmailAndPassword(email, PASSWORD), TIMEOUT_S, TimeUnit.SECONDS).user
        assertEquals(uid to true, user?.uid to user?.isEmailVerified)
    }

    @Test
    fun signingUpTheSameEmailTwiceFailsNamingTheCall() {
        val email = "helper-${UUID.randomUUID()}@example.com"
        EmulatorAccounts.signUpVerified(email, PASSWORD)

        val error =
            assertThrows(IllegalStateException::class.java) { EmulatorAccounts.signUpVerified(email, PASSWORD) }

        assertTrue(error.message.orEmpty().contains("Signing up $email"))
    }

    @Test
    fun aReadGivesTheDocumentAndAMissingOneIsEmptyUnlessTheCallerSaysOtherwise() {
        EmulatorRest.seedDocument("$collection/a", mapOf("name" to "A"))

        val fields = EmulatorAdminReads.read("$collection/a").getJSONObject("fields")

        assertEquals("A", fields.getJSONObject("name").getString("stringValue"))
        assertEquals(0, EmulatorAdminReads.read("$collection/missing").length())
        assertThrows(IllegalStateException::class.java) {
            EmulatorAdminReads.read("$collection/missing", missingIsEmpty = false)
        }
    }

    @Test
    fun aQueryAnswersTheMatchingDocumentsOnly() {
        EmulatorRest.seedDocument("$collection/a", mapOf("name" to "A"))
        EmulatorRest.seedDocument("$collection/b", mapOf("name" to "B"))
        val filter =
            JSONObject()
                .put("field", JSONObject().put("fieldPath", "name"))
                .put("op", "EQUAL")
                .put("value", JSONObject().put("stringValue", "B"))
        val query =
            JSONObject()
                .put("from", JSONArray().put(JSONObject().put("collectionId", collection)))
                .put("where", JSONObject().put("fieldFilter", filter))

        val rows = EmulatorAdminReads.query(query)

        val names =
            (0 until rows.length()).mapNotNull { rows.getJSONObject(it).optJSONObject("document")?.getString("name") }
        assertEquals(listOf(EmulatorRest.document("$collection/b")), names)
    }

    @Test
    fun aCollectionOfMoreThanOnePageIsReadWholeAndAnEmptyOneIsEmpty() {
        val ids = (0 until MORE_THAN_A_PAGE).map { "d$it" }
        val writes =
            ids.map {
                JSONObject().put(
                    "update",
                    JSONObject().put("name", EmulatorRest.document("$collection/$it")).put("fields", JSONObject()),
                )
            }
        EmulatorRest.commitAsAdmin(*writes.toTypedArray(), idempotent = true)

        assertEquals(ids.sorted(), EmulatorAdminReads.ids(collection).sorted())
        assertEquals(MORE_THAN_A_PAGE, EmulatorAdminReads.documents(collection).size)
        assertEquals(0, EmulatorAdminReads.documents("$collection-empty").size)
    }

    private companion object {
        const val PASSWORD = "correct-horse-battery"
        const val TIMEOUT_S = 30L
        const val MORE_THAN_A_PAGE = 160
    }
}
