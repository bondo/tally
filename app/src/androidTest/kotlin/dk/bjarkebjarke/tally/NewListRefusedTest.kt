package dk.bjarkebjarke.tally

import android.content.Context
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dk.bjarkebjarke.tally.home.HOME_TAG
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.TimeUnit

// trace: M2-128.4.2.1 SYNC-02.6
// trace: M2-128.4.2

/**
 * M2-128.4.2.1: a new list with three items, made offline and still open, that the server refuses, also when it is
 * sent again: the screen leaves it for the home, and one message counts the four changes. It does not say that the
 * list is gone, which only this user had.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class NewListRefusedTest {
    @get:Rule(order = 0)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val steps = JourneySteps(compose, context) {}
    private val suffix = UUID.randomUUID().toString().take(SUFFIX)
    private val list = "List $suffix"
    private val counts =
        (1..LOST).map { context.resources.getQuantityString(R.plurals.open_list_changes_dropped, it, it) }

    /** Every message seen by [look]. */
    private val seen = mutableSetOf<String>()

    @Before
    fun setUp() {
        EmulatorRest.requireRunning()
        compose.enableAccessibilityChecks()
    }

    @After
    fun tearDown() = FirebaseAuth.getInstance().signOut()

    @Test
    fun anOpenNewListRefusedForGoodIsLeftWithOneMessageThatCountsItAndItsItems() {
        val email = "refused-$suffix@example.com"
        steps.createAccount(email, PASSWORD, NAME)
        steps.verifyEmail(email)
        steps.saveNameIfAsked(NAME)
        val db = FirebaseFirestore.getInstance() // the app's
        answer(db.waitForPendingWrites()) // of the sign-up: only the list and its items are refused below
        answer(db.disableNetwork())
        steps.createList(list, collection = false)
        ITEMS.forEach { steps.addItem(it) }
        // Another user's list has its id on the server: the create is refused each time, and the list cannot be read.
        val id = answer(db.collection("lists").whereEqualTo("name", list).get(Source.CACHE)).single().id
        EmulatorRest.seedFields("lists/$id", mapOf("name" to OTHERS, "kind" to "PLAIN", "createdBy" to "bo"))
        answer(db.enableNetwork())

        val said = { "messages seen: $seen" }
        steps.await("\"${counts.last()}\" on the home", seen = said) {
            look() == setOf(counts.last()) && steps.hasTag(HOME_TAG) && !steps.has(R.string.open_list_add_item)
        }
        // The count may grow while it shows; nothing else is said, so not that the list is no longer available.
        assertEquals("messages before the last count", emptySet<String>(), seen - counts)
        seen.clear()
        val shown = compose.mainClock.currentTime // the clock a message's time on the screen runs on
        var over = shown
        var last = SystemClock.uptimeMillis()
        steps.await("the message to go, and none to follow it for $QUIET_MS ms", 2 * JourneySteps.TIMEOUT_MS, said) {
            if (look().isNotEmpty()) {
                over = compose.mainClock.currentTime
                last = SystemClock.uptimeMillis()
            }
            SystemClock.uptimeMillis() - last > QUIET_MS
        }
        assertEquals("messages from the last count on", setOf(counts.last()), seen)
        assertTrue("the message showed for ${over - shown} ms: more than once", over - shown < ONCE_MS)
        steps.awaitText(R.string.lists_empty_title) // the lists are read: this user has no other
        // Assertions run no accessibility check, only actions do; now, as a snackbar fails the touch target check.
        compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()
        assertFalse("$list is still on the Lists screen", steps.hasExactText(list))
        assertEquals(OTHERS, AdminReads.field("lists/$id", "name"))
        assertEquals(emptyList<String>(), AdminReads.ids("lists/$id/items"))
    }

    /** The texts of the snackbars on the screen now, whatever they say, noted in [seen]. */
    private fun look(): Set<String> {
        val inSnackbar = hasAnyAncestor(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss))
        val now =
            compose
                .onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text) and inSnackbar)
                .fetchSemanticsNodes()
                .flatMap { it.config[SemanticsProperties.Text] }
                .map { it.text }
                .toSet()
        seen += now
        return now
    }

    private fun <T> answer(task: Task<T>): T = Tasks.await(task, JourneySteps.TIMEOUT_MS, TimeUnit.MILLISECONDS)

    private companion object {
        const val PASSWORD = "correct-horse-battery"
        const val NAME = "Alma Andersen"
        const val OTHERS = "Not Alma's"
        const val SUFFIX = 6
        const val QUIET_MS = 2_000L
        const val ONCE_MS = 6_000L // a message shows for 4 s
        val ITEMS = listOf("Milk", "Eggs", "Bread")
        val LOST = 1 + ITEMS.size
    }
}
