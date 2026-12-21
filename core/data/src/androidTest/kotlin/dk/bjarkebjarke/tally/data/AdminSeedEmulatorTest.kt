package dk.bjarkebjarke.tally.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

/**
 * M2-50.4: the admin write of :core:testing-android seeds a document past the project's rules (the Firestore emulator's
 * `Authorization: Bearer owner`), and the same write as a signed-in user is denied by them.
 */
@RunWith(AndroidJUnit4::class)
class AdminSeedEmulatorTest {
    private lateinit var app: FirebaseApp
    private var rulesReplaced = false

    @Before
    fun setUp() {
        EmulatorRest.requireRunning()
        app = FirebaseEmulator.app(InstrumentationRegistry.getInstrumentation().targetContext)
        FirebaseEmulator.restoreProjectRules()
    }

    @After
    fun tearDown() {
        if (::app.isInitialized) FirebaseAuth.getInstance(app).signOut()
        if (rulesReplaced) FirebaseEmulator.restoreProjectRules()
    }

    @Test
    fun anAdminWritePastTheRulesStoresTheDocument() {
        val id = UUID.randomUUID().toString()

        EmulatorRest.seedDocument("seeded/$id", mapOf("greeting" to "hello"))

        // Read back under allow-all rules: the project's own rules would deny this read too.
        rulesReplaced = true
        FirebaseEmulator.loadAllowAllRules()
        val snapshot =
            Tasks.await(
                FirebaseEmulator
                    .firestore(app)
                    .collection("seeded")
                    .document(id)
                    .get(Source.SERVER),
                TIMEOUT_S,
                TimeUnit.SECONDS,
            )
        assertEquals("hello", snapshot.getString("greeting"))
    }

    @Test
    fun theSameWriteAsASignedInUserIsDenied() {
        val auth = FirebaseAuth.getInstance(app)
        Tasks.await(
            auth.createUserWithEmailAndPassword("seed-${UUID.randomUUID()}@example.com", "correct-horse-battery"),
            TIMEOUT_S,
            TimeUnit.SECONDS,
        )
        val document = FirebaseEmulator.firestore(app).collection("seeded").document(UUID.randomUUID().toString())

        val error =
            assertThrows(ExecutionException::class.java) {
                Tasks.await(document.set(mapOf("greeting" to "hello")), TIMEOUT_S, TimeUnit.SECONDS)
            }

        val cause = error.cause as FirebaseFirestoreException
        assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, cause.code)
    }

    @Test
    fun anAdminReadPastTheRulesSeesASeededDocumentAndASeededCollectionAndNothingElse() {
        val id = UUID.randomUUID().toString()
        val missing = UUID.randomUUID().toString()
        EmulatorRest.seedDocument("seededRead/$id/items/a", mapOf("n" to "1"))

        assertEquals(
            listOf(true, false, listOf("a"), emptyList<String>()),
            listOf(
                EmulatorAdminReads.exists("seededRead/$id/items/a"),
                EmulatorAdminReads.exists("seededRead/$id/items/b"),
                EmulatorAdminReads.ids("seededRead/$id/items"),
                EmulatorAdminReads.ids("seededRead/$missing/items"),
            ),
        )
    }

    @Test
    fun anAdminReadOnAStoppedPortFailsNamingTheService() {
        val error =
            assertThrows(AssertionError::class.java) { EmulatorAdminReads.exists("seeded/x", port = UNUSED_PORT) }

        assertTrue(error.message.orEmpty().contains("Firestore emulator is not reachable"))
    }

    @Test
    fun aRestCallToAStoppedPortFailsNamingTheService() {
        val error =
            assertThrows(AssertionError::class.java) {
                EmulatorRest.seedDocument("seeded/x", mapOf("a" to "b"), port = UNUSED_PORT)
            }

        assertTrue(error.message.orEmpty().contains("Firestore emulator is not reachable"))
    }

    @Test
    fun loadingRulesOnAStoppedPortFailsNamingTheFirestoreService() {
        val error = assertThrows(AssertionError::class.java) { EmulatorRest.putRules("rules", port = UNUSED_PORT) }

        assertTrue(error.message.orEmpty().contains("Firestore emulator is not reachable"))
    }

    private companion object {
        const val TIMEOUT_S = 30L
        const val UNUSED_PORT = 1
    }
}
