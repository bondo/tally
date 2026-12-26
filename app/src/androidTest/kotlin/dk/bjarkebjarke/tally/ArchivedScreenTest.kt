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
import dk.bjarkebjarke.tally.domain.list.ArchivedLists
import dk.bjarkebjarke.tally.domain.list.Archiving
import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.home.ARCHIVED_TAG
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import javax.inject.Inject

// trace: M2-199.3.1 LIST-06.2

/**
 * LIST-06.2 on the M2-57 harness: a list archived through the repository (the menu entry is M2-199.3.2's) is off the
 * Lists screen, behind the "Archived" row; it opens from the Archived screen, and Back returns there.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class ArchivedScreenTest {
    @get:Rule(order = 0)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    @Inject
    lateinit var lists: Lists

    @Inject
    lateinit var archive: ArchivedLists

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
        steps.backToListsFromList()

        val id =
            runBlocking {
                withTimeout(TIMEOUT_MS) {
                    lists.overview().mapNotNull { read -> read?.lists?.firstOrNull { it.name == name }?.id }.first()
                }
            }
        assertEquals(Archiving.Sent, runBlocking { archive.archive(id) })

        val row = context.getString(R.string.lists_archived_row, 1)
        steps.await("the Archived row alone") { steps.hasExactText(row) && !steps.anyNode(hasText(name)) }
        compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()
        compose.onNodeWithText(row).performClick()
        steps.awaitName(name)
        compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()

        steps.openList(name)
        compose.onNodeWithContentDescription(context.getString(R.string.open_list_back)).performClick()
        steps.awaitTag(ARCHIVED_TAG)
        steps.await("the open list to go") { !steps.has(R.string.open_list_add_item) }
        compose.onNodeWithContentDescription(context.getString(R.string.open_list_back)).performClick()
        steps.awaitName(row)
        steps.signOutFromAccount()
    }

    private companion object {
        const val PASSWORD = "correct-horse-battery"
        const val NAME = "Alma Andersen"
        const val SUFFIX = 6
        const val TIMEOUT_MS = 30_000L
    }
}
