package dk.bjarkebjarke.tally

import android.content.Context
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dk.bjarkebjarke.tally.testing.android.AuthEmulator
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * M2-50.3 (owner decision 7576210653 item 1, F2 to F4): the real MainActivity on the Hilt graph of the test
 * application,
 * against the emulator suite. The base of every flow test (M2-50.1, M2-51, M2-52).
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class SignedOutLaunchTest {
    @get:Rule(order = 0)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    lateinit var endpoints: Set<@JvmSuppressWildcards FirebaseEndpoints>

    /** P15: ATF checks (touch target size, contrast, labels) run before every action of every test in this class. */
    @Before
    fun enableChecks() = compose.enableAccessibilityChecks()

    @Before
    fun inject() =
        EntryPointAccessors
            .fromApplication(
                ApplicationProvider.getApplicationContext<Context>(),
                AppSetUpEntryPoint::class.java,
            ).let { endpoints = it.firebaseEndpoints() }

    @Test
    fun aSignedOutLaunchShowsTheSignInScreen() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        compose.waitUntil(TIMEOUT_MS) {
            compose
                .onAllNodes(
                    androidx.compose.ui.test
                        .hasText(context.getString(R.string.app_tag)),
                ).fetchSemanticsNodes()
                .isNotEmpty()
        }
        compose.onNodeWithText(context.getString(R.string.app_tag)).assertExists()
        // Assertions run no accessibility check; only actions do, so run them on the whole screen.
        compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()
    }

    /**
     * The graph is live: the app's Auth instance is the one on the emulator suite, so an account made through it is
     * there.
     */
    @Test
    fun theAuthInstanceOfTheAppIsTheEmulatorOne() {
        assertTrue("the test graph binds the emulator endpoints", endpoints.isNotEmpty())
        val email = "launch-${UUID.randomUUID()}@example.com"
        val auth = FirebaseAuth.getInstance()
        try {
            Tasks.await(auth.createUserWithEmailAndPassword(email, "launch-test-1"), TIMEOUT_MS, TimeUnit.MILLISECONDS)
            assertEquals(
                "the emulator holds the account the app made",
                1,
                AuthEmulator.accounts(email).length(),
            )
        } finally {
            auth.currentUser?.let { Tasks.await(it.delete(), TIMEOUT_MS, TimeUnit.MILLISECONDS) }
            auth.signOut()
        }
    }

    /**
     * R2-01 of PR 807: runs first (the order is by name) and ends with the process-wide default Firestore instance
     * initialised.
     * The tests after it must still get a fresh instance (FlowHarnessRule), or their graph's useEmulator throws.
     */
    @Test
    fun aLeavesAFirestoreInstanceInitialised() {
        val firestore = FirebaseFirestore.getInstance()
        runCatching { firestore.useEmulator("10.0.2.2", EmulatorRest.FIRESTORE_PORT) }
        Tasks.await(firestore.waitForPendingWrites(), TIMEOUT_MS, TimeUnit.MILLISECONDS)
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
