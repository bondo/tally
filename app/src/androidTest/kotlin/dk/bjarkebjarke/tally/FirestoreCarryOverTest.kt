package dk.bjarkebjarke.tally

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.FirebaseFirestore
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.components.SingletonComponent
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.util.concurrent.TimeUnit

@EntryPoint
@InstallIn(SingletonComponent::class)
interface FirestoreSessionEntryPoint {
    fun firestoreSession(): FirestoreSession
}

/**
 * R2-01 and R3-01 of PR 807, without MainActivity so no timing is involved: one test leaves the process-wide default
 * Firestore instance initialised, and the next test's graph must still get a fresh one (FlowHarnessRule), or the
 * session's clear throws from useEmulator. The order is by name.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class FirestoreCarryOverTest {
    @get:Rule
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @Test
    fun aLeavesTheDefaultInstanceInitialised() {
        val firestore = FirebaseFirestore.getInstance()
        firestore.useEmulator("10.0.2.2", EmulatorRest.FIRESTORE_PORT)
        Tasks.await(firestore.waitForPendingWrites(), TIMEOUT_SECONDS, TimeUnit.SECONDS)
    }

    @Test
    fun bTheNextGraphClearsItsSessionOnAFreshInstance() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val session =
            EntryPointAccessors
                .fromApplication(context, FirestoreSessionEntryPoint::class.java)
                .firestoreSession()
        assertTrue("the session clears its Firestore instance", runBlocking { session.clear() })
    }

    private companion object {
        const val TIMEOUT_SECONDS = 10L
    }
}
