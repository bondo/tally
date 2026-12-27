package dk.bjarkebjarke.tally

import android.content.Context
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

// trace: M2-199.3.2 LIST-06.2
// trace: M2-199.3.3.1 LIST-06.1 LIST-06.3 LIST-06.4

/**
 * LIST-06.1 to .4 on the M2-57 harness: a list is archived in its menu, is off the Lists screen behind the "Archived"
 * row, opens from the Archived screen where an item is ticked, and Bring back puts it on the Lists screen again.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class ArchivedScreenTest {
    @get:Rule(order = 0)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val steps = JourneySteps(compose, context) {}
    private val name = "Trip " + UUID.randomUUID().toString().take(SUFFIX)
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun setUp() {
        EmulatorRest.requireRunning()
        compose.enableAccessibilityChecks()
    }

    @After
    fun tearDown() {
        scenario?.close()
        FirebaseAuth.getInstance().signOut()
    }

    @Test
    fun anArchivedListIsBehindTheArchivedRowAndOpensFromThere() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        val email = "archived-${UUID.randomUUID()}@example.com"
        steps.createAccount(email, PASSWORD, NAME)
        steps.verifyEmail(email)
        steps.saveNameIfAsked(NAME)
        steps.createList(name, collection = false)
        steps.addItem(ITEM)

        chooseInMenu(R.string.open_list_archive)
        val moved = context.getString(R.string.home_list_archived, name)
        val row = context.getString(R.string.lists_archived_row, 1)
        steps.await("the message of where the list is") { steps.hasExactText(moved) }
        steps.await("the Archived row alone") { steps.hasExactText(row) && !steps.anyNode(hasText(name)) }
        // The snackbar's own node fails the touch target check of the next action (M2-51): let it go first.
        steps.await("the archived message to go") { !steps.hasExactText(moved) }
        compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()

        compose.onNodeWithText(row).performClick()
        steps.awaitName(name)
        compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()
        steps.openList(name)
        steps.tickHave(ITEM)

        chooseInMenu(R.string.open_list_bring_back)
        steps.awaitText(R.string.open_list_brought_back)
        steps.await("the brought back message to go") { !steps.has(R.string.open_list_brought_back) }
        compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()
        // No archived list is left, so the Archived screen under the open list has closed (LIST-06.4)
        steps.backToListsFromList()
        steps.awaitName(name)
        steps.await("no Archived row") { !steps.anyNode(hasText(row)) }
        steps.signOutFromAccount()
    }

    private fun chooseInMenu(entry: Int) {
        compose.onNodeWithContentDescription(context.getString(R.string.open_list_menu)).performClick()
        compose.onNodeWithText(context.getString(entry)).performClick()
    }

    private companion object {
        const val PASSWORD = "correct-horse-battery"
        const val NAME = "Alma Andersen"
        const val SUFFIX = 6
        const val ITEM = "Passport"
    }
}
