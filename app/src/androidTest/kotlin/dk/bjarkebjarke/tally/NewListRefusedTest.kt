package dk.bjarkebjarke.tally

import android.content.Context
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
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
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.TimeUnit

// trace: M2-128.4.2 SYNC-02.4 SYNC-02.6

/**
 * M2-128.4.2: a new list with three items, made offline and still open, that the server refuses, also when it is sent
 * again: the screen leaves it and one message counts the four changes. It does not say that the list is gone, which
 * only this user had.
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
        answer(db.disableNetwork())
        steps.createList(list, collection = false)
        ITEMS.forEach { steps.addItem(it) }
        // Another user's list has its id on the server: the create is refused each time, and the list cannot be read.
        val id = answer(db.collection("lists").whereEqualTo("name", list).get(Source.CACHE)).single().id
        EmulatorRest.seedFields("lists/$id", mapOf("name" to "Not Alma's", "kind" to "PLAIN", "createdBy" to "bo"))
        answer(db.enableNetwork())

        val lost = context.resources.getQuantityString(R.plurals.open_list_changes_dropped, LOST, LOST)
        var gone = false
        steps.await("\"$lost\"") {
            gone = gone || steps.has(R.string.open_list_gone)
            steps.hasExactText(lost)
        }
        steps.awaitTag(HOME_TAG)
        steps.await("the message to go") {
            gone = gone || steps.has(R.string.open_list_gone)
            !steps.hasExactText(lost)
        }
        assertFalse("the app also said that the list is no longer available", gone)
        assertFalse("$list is still on the Lists screen", steps.hasExactText(list))
    }

    private fun <T> answer(task: Task<T>): T = Tasks.await(task, JourneySteps.TIMEOUT_MS, TimeUnit.MILLISECONDS)

    private companion object {
        const val PASSWORD = "correct-horse-battery"
        const val NAME = "Alma Andersen"
        const val SUFFIX = 6
        val ITEMS = listOf("Milk", "Eggs", "Bread")
        val LOST = 1 + ITEMS.size
    }
}
