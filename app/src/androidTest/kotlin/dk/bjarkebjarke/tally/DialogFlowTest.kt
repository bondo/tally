package dk.bjarkebjarke.tally

import android.content.Context
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.testing.BindValue
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.UninstallModules
import dk.bjarkebjarke.tally.account.DELETE_ACCOUNT_ERROR_TAG
import dk.bjarkebjarke.tally.account.DELETE_ACCOUNT_TRANSFER_TAG
import dk.bjarkebjarke.tally.account.SIGN_OUT_QUESTION_TAG
import dk.bjarkebjarke.tally.connectivity.ConnectivityModule
import dk.bjarkebjarke.tally.domain.connectivity.Connectivity
import dk.bjarkebjarke.tally.domain.connectivity.ConnectivityUpdates
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.android.AuthEmulator
import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Date
import java.util.UUID

// trace: M2-148 AUTH-03.2 AUTH-03.4 AUTH-04.2

/**
 * M2-148 (#1134): the dialogs no other flow opens, once each on the device, ATF checks on (P15): the sign-out question
 * and the delete check's error while the app is told it is offline, and "transfer first" for an owner with another
 * member. Only the app's own connectivity answer is faked; Auth and Firestore are the emulators.
 */
@HiltAndroidTest
@UninstallModules(ConnectivityModule::class)
@RunWith(AndroidJUnit4::class)
class DialogFlowTest {
    @get:Rule(order = 0)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private val network = FakeConnectivity(online = true)

    @BindValue
    @JvmField
    val connectivity: Connectivity = network

    @BindValue
    @JvmField
    val connectivityUpdates: ConnectivityUpdates = network

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val steps = JourneySteps(compose, context) { }
    private val account = AccountSteps(compose, context, steps)
    private val email = "dialog-${UUID.randomUUID()}@example.com"

    @Before
    fun setUp() {
        compose.enableAccessibilityChecks()
    }

    @After
    fun tearDown() {
        FirebaseAuth.getInstance().signOut()
    }

    @Test
    fun offlineSignOutAsksFirstAndOfflineDeleteSaysItNeedsAConnection() {
        account.signUpVerified(email, PASSWORD, NAME)
        val uid = account.uidOf(email)
        account.openAccount()
        network.online = false

        steps.text(R.string.account_sign_out).performScrollTo().performClick()
        awaitDialog(SIGN_OUT_QUESTION_TAG, R.string.sign_out_may_not_be_sent)
        dismiss(SIGN_OUT_QUESTION_TAG, R.string.sign_out_cancel)

        steps.text(R.string.account_delete).performScrollTo().performClick()
        awaitDialog(DELETE_ACCOUNT_ERROR_TAG, R.string.needs_connection)
        dismiss(DELETE_ACCOUNT_ERROR_TAG, R.string.delete_account_ok)

        // Negative: neither dialog deleted the account or signed the user out; online, Sign out asks nothing.
        assertTrue(AuthEmulator.accountExists(uid))
        network.online = true
        account.signOut()
    }

    @Test
    fun anOwnerWithAnotherMemberIsToldToTransferFirst() {
        account.signUpVerified(email, PASSWORD, NAME)
        steps.createHousehold(HOUSEHOLD)
        steps.backToLists()
        addSecondMember()
        val uid = account.uidOf(email)
        account.openAccount()

        steps.text(R.string.account_delete).performScrollTo().performClick()
        awaitDialog(DELETE_ACCOUNT_TRANSFER_TAG, R.string.delete_account_transfer_title)
        dismiss(DELETE_ACCOUNT_TRANSFER_TAG, R.string.delete_account_ok)
        // Negative: nothing is deleted before the transfer (AUTH-04.2).
        assertTrue(AuthEmulator.accountExists(uid))
        assertNotNull(EmulatorAdminReads.stringField("users/$uid", "householdId"))
        account.signOut()
    }

    /** Another member of the signed-in owner's household, seeded past the rules once the household is on the server. */
    private fun addSecondMember() {
        val user = "users/${FirebaseAuth.getInstance().currentUser!!.uid}"
        steps.await("the household on the server") {
            EmulatorAdminReads.stringField(user, "householdId") != null
        }
        val household = EmulatorAdminReads.stringField(user, "householdId")
        EmulatorRest.seedFields(
            "households/$household/members/other-${UUID.randomUUID()}",
            mapOf("displayName" to "Bo Berg", "role" to "member", "joinedAt" to Date()),
        )
    }

    /** The dialog with [tag], showing [text]; ATF runs on every root, the dialog's included. */
    private fun awaitDialog(
        tag: String,
        text: Int,
    ) {
        steps.awaitTag(tag)
        steps.await("the dialog's text") { account.dialogHas(text) }
        reportingAccessibilityFailures { compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks() }
    }

    private fun dismiss(
        tag: String,
        button: Int,
    ) {
        account.dialogButton(button).performClick()
        steps.await("the dialog \"$tag\" to go") { !steps.hasTag(tag) }
    }

    private companion object {
        const val PASSWORD = "correct-horse-battery"
        const val NAME = "Alma Andersen"
        const val HOUSEHOLD = "Andersen Home"
    }
}
