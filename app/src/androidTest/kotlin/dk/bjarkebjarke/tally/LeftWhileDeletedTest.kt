package dk.bjarkebjarke.tally

import android.content.Context
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isNotEnabled
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.testing.BindValue
import dagger.hilt.android.testing.BindValueIntoSet
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.UninstallModules
import dk.bjarkebjarke.tally.data.session.FirestoreEmulator
import dk.bjarkebjarke.tally.home.HOME_TAG
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import dk.bjarkebjarke.tally.testing.android.SlowLink
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

// trace: M2-330.1.1 LIST-04.3 SYNC-03.1
// trace: M2-335.1 SYNC-03.1
// trace: M2-335.1.1 SYNC-03.1

/**
 * M2-330.1.1 on the emulators: a shared list is left with Back while its delete is on its way over a connection that
 * hangs ([SlowLink]) and is then lost. The home hides the list meanwhile, then says that this needs a connection and
 * shows the list again, which the server still has. Stop sharing, off in the menu meanwhile (M2-335.1), fails the same
 * way: the home says so (M2-335.1.1), and the list is still shared on the server.
 */
@HiltAndroidTest
@UninstallModules(EmulatorSuiteTestModule::class)
@RunWith(AndroidJUnit4::class)
class LeftWhileDeletedTest {
    private val link = SlowLink(EmulatorRest.HOST, EmulatorRest.FIRESTORE_PORT, delayMs = 0)

    @BindValue
    @JvmField
    val firestore: FirestoreEmulator = FirestoreEmulator("127.0.0.1", link.localPort)

    @BindValueIntoSet
    @JvmField
    val auth: FirebaseEndpoints = EmulatorSuiteTestModule.authEmulator()

    @get:Rule(order = 0)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val steps = JourneySteps(compose, context) {}
    private val suffix = UUID.randomUUID().toString().take(SUFFIX)
    private val list = "Ours $suffix"

    /** A list that stays, so that the home without [list] is one that has read its lists. */
    private val other = "Mine $suffix"

    /** P15: ATF checks run before every action. */
    @Before
    fun setUp() {
        EmulatorRest.requireRunning()
        compose.enableAccessibilityChecks()
    }

    @After
    fun tearDown() {
        FirebaseAuth.getInstance().signOut()
        link.close()
    }

    @Test
    fun aSharedListLeftWhileItsDeleteLosesTheConnectionIsBackAndTheHomeSaysWhy() {
        val id = anOpenSharedList()
        val sent = link.beforeSending(FLAG) { link.stall() }
        compose.onNodeWithContentDescription(context.getString(R.string.open_list_menu)).performClick()
        steps.awaitText(R.string.open_list_stop_sharing) // the screen knows that it is shared
        steps.text(R.string.open_list_delete).performClick()
        steps.awaitText(R.string.delete_list_title)
        steps.text(R.string.delete_list_confirm).performClick()
        steps.await("the delete on its way") { sent.isCompleted }
        assertTrue("the list is open till its delete is answered", steps.has(R.string.open_list_add_item))

        steps.backToListsFromList()
        steps.await("the home without the list") {
            onTheHome() && steps.hasExactText(other) && !steps.hasExactText(list)
        }
        assertFalse("said before the connection was lost", steps.has(R.string.needs_connection))

        link.cut()
        steps.await("the message on the home") { onTheHome() && steps.has(R.string.needs_connection) }
        steps.awaitName(list)
        assertFalse("a list that is there was said to be gone", steps.has(R.string.open_list_gone))
        // Only actions run the accessibility checks.
        // A snackbar without a button fails them, so it goes first.
        steps.await("the message to go") { !steps.has(R.string.needs_connection) }
        compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()
        assertEquals(list, AdminReads.field("lists/$id", "name"))
        assertNull(AdminReads.field("lists/$id", FLAG))
    }

    @Test
    fun aListLeftWhileItsStopSharingLosesTheConnectionIsStillSharedAndTheHomeSaysThatItFailed() {
        val id = anOpenSharedList()
        val household = AdminReads.field("lists/$id", "sharedWith")
        val stop = hasText(context.getString(R.string.open_list_stop_sharing))
        val menu = compose.onNodeWithContentDescription(context.getString(R.string.open_list_menu))
        menu.performClick()
        steps.await("the share to end") { steps.anyNode(stop and isEnabled()) }
        val sent = link.beforeSending("sharedWith") { link.stall() }
        compose.onNode(stop).performClick()
        steps.awaitText(R.string.stop_sharing_title)
        steps.text(R.string.stop_sharing_confirm).performClick()
        steps.await("the change on its way") { sent.isCompleted }
        menu.performClick()
        steps.await("Stop sharing off") { steps.anyNode(stop and isNotEnabled()) }
        Espresso.pressBack() // the menu
        steps.await("the menu to go") { !steps.anyNode(stop) }
        steps.backToListsFromList()
        steps.await("the home with the list") { onTheHome() && steps.hasExactText(list) }
        assertFalse("said before the connection was lost", steps.has(R.string.share_list_failed))

        link.cut()
        steps.await("the message on the home") { onTheHome() && steps.has(R.string.share_list_failed) }
        steps.await("the message to go") { !steps.has(R.string.share_list_failed) }
        compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()
        assertEquals(household, AdminReads.field("lists/$id", "sharedWith"))
    }

    /** A new user's list, shared with their household and open; its id. */
    private fun anOpenSharedList(): String {
        val email = "left-$suffix@example.com"
        steps.createAccount(email, PASSWORD, NAME)
        steps.verifyEmail(email)
        steps.saveNameIfAsked(NAME)
        steps.createHousehold(HOUSEHOLD)
        steps.backToLists()
        steps.createList(other, collection = false)
        steps.backToListsFromList()
        steps.createList(list, collection = false)
        val id = steps.awaitListId(list)
        steps.shareList()
        steps.await("the list shared on the server") {
            AdminReads.field("lists/$id", "sharedWith") !in listOf(null, "null")
        }
        return id
    }

    private fun onTheHome() = steps.hasTag(HOME_TAG) && !steps.has(R.string.open_list_add_item)

    private companion object {
        const val PASSWORD = "correct-horse-battery"
        const val NAME = "Alma Andersen"
        const val HOUSEHOLD = "Andersen Home"
        const val SUFFIX = 6

        /** The write of the flag names it; so does the start's query of flagged lists, which is long over by then. */
        const val FLAG = "deleting"
    }
}
