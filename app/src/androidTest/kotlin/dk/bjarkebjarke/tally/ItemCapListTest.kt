package dk.bjarkebjarke.tally

import android.content.Context
import android.os.SystemClock
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.sortItems
import dk.bjarkebjarke.tally.openlist.OPEN_LIST_ITEMS_TAG
import dk.bjarkebjarke.tally.testing.android.AuthEmulator
import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import dk.bjarkebjarke.tally.testing.android.pageThrough
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.util.Date
import java.util.UUID
import java.util.concurrent.TimeUnit

// trace: M2-62
// trace: M2-260.1.1

/**
 * M2-62 (M2.md section 7, F15; L2, L8, L12): a collection list of 2,000 items (the cap), seeded with the emulator's
 * admin access, opens for its creator on the M2-50.3 harness. Progress is "k of 2000" from the stored counters, the
 * first item by L12's order is at the top, scrolling reaches the last one, ticking it is a counted write at the cap
 * (k + 1 on screen and on the list document), and Add item says the list is full while the server still holds 2,000
 * items. A crash or an ANR fails the run itself; the crash log is checked as well.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class ItemCapListTest {
    @get:Rule(order = 0)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val listId = "li${UUID.randomUUID().toString().take(ID_LENGTH)}"
    private val items = seededItems()
    private val have = items.count { it.have }
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun seed() {
        EmulatorRest.requireRunning()
        runCatching { Runtime.getRuntime().exec(arrayOf("logcat", "-b", "crash", "-c")).waitFor() }.let {}
        val user = newUser()
        val household = "hh${UUID.randomUUID().toString().take(ID_LENGTH)}"
        val now = Instant.now()
        EmulatorRest.seedFields("users/$user", mapOf("householdId" to household, "name" to "Ann"))
        EmulatorRest.seedFields(
            "households/$household",
            mapOf(
                "name" to "Home",
                "createdBy" to user,
                "createdAt" to Date(),
                "ownerUid" to user,
                "deleted" to false,
            ),
        )
        EmulatorRest.seedFields(
            "households/$household/members/$user",
            mapOf("role" to "owner", "displayName" to "Ann", "joinedAt" to Date()),
        )
        EmulatorRest.seedFields(
            "lists/$listId",
            mapOf(
                "kind" to "COLLECTION",
                "name" to LIST,
                "createdBy" to user,
                "sharedWith" to household,
                "schemaVersion" to 1,
                "createdAt" to Date(),
                "updatedAt" to Date(),
                "itemCount" to items.size,
                "haveCount" to have,
            ),
        )
        items.chunked(BATCH).forEach { batch ->
            EmulatorRest.commitAsAdmin(*batch.map { write(it, user, now) }.toTypedArray(), idempotent = true)
        }
    }

    /** P15: ATF checks run before every action of every test in this class. */
    @Before
    fun enableChecks() = compose.enableAccessibilityChecks()

    @After
    fun signOut() {
        scenario?.close()
        FirebaseAuth.getInstance().signOut()
    }

    @Test
    fun aListAtTheCapOpensAtItsFirstItemAndScrollsToItsLastAndTheLastCanBeTicked() {
        openTheList()
        compose.onNodeWithText(progress(have)).assertIsDisplayed()
        compose
            .onNodeWithTag(OPEN_LIST_ITEMS_TAG)
            .onChildren()
            .onFirst()
            .assert(hasText(FIRST))

        scrollThroughEveryItem()
        compose.onNodeWithText(LAST).assertIsDisplayed()

        compose.onNodeWithContentDescription(context.getString(R.string.open_list_have_it, LAST)).performClick()
        waitForText(progress(have + 1))
        compose.waitUntil(WAIT_MS) { serverHaveCount() == have + 1 }
        assertEquals(ITEM_CAP, serverItemIds().size)
        assertNoCrash()
    }

    @Test
    fun addItemOnAListAtTheCapSaysItIsFullAndAddsNothing() {
        openTheList()
        compose.onNodeWithText(context.getString(R.string.open_list_add_item)).performClick()
        val nameField = hasSetTextAction() and hasText(context.getString(R.string.item_sheet_name))
        compose.onNode(nameField).performTextInput(NEW)
        // The name field's keyboard action is Next on a collection, so Add is tapped. With the soft keyboard up the
        // sheet's content scrolls and Add can lie below its visible part; a user scrolls to it, so the test does. A
        // node clipped away has empty bounds and a click lands on the scrim, so Add must be displayed before the tap.
        val add = hasText(context.getString(R.string.item_sheet_add)) and hasClickAction()
        compose.onNode(add).performScrollTo()
        awaitStill(add)
        compose.onNode(add).assertIsDisplayed()
        compose.onNode(add).performClick()

        waitForText(context.getString(R.string.item_sheet_full))
        assertEquals(ITEM_CAP, serverItemIds().size)
        assertFalse("the new item is not on the server", NEW in serverItemNames())
        assertNoCrash()
    }

    private fun openTheList() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(WAIT_MS) { compose.onAllNodes(hasText(LIST)).fetchSemanticsNodes().isNotEmpty() }
        // L2: the overview shows the stored counters with no item read.
        compose.onNodeWithText(progress(have)).assertIsDisplayed()
        compose.onNodeWithText(LIST).performClick()
        compose.waitUntil(LOAD_MS) { compose.onAllNodes(hasText(FIRST)).fetchSemanticsNodes().isNotEmpty() }
        // Assertions run no accessibility check; only actions do, so run them on the whole open list.
        compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()
    }

    /**
     * M2-260.1.1: every one of the items comes on screen, in L12's order, down to the last. It jumps a screenful at a
     * time: performScrollToNode animates each screenful, which was most of this test's time. The jumps use
     * performSemanticsAction, since performScrollToIndex would run the accessibility checks at each one. The last
     * [SCROLLED_ROWS] rows are then scrolled to as before, so the list's own scrolling is still exercised.
     */
    private fun scrollThroughEveryItem() {
        val list = compose.onNodeWithTag(OPEN_LIST_ITEMS_TAG)
        val jump: (Int) -> Unit = { index -> list.performSemanticsAction(SemanticsActions.ScrollToIndex) { it(index) } }
        pageThrough(sortItems(ListKind.COLLECTION, items).map { it.name }, jump) {
            list
                .onChildren()
                .fetchSemanticsNodes()
                .map { row -> row.config[SemanticsProperties.Text].first().text }
        }
        jump(items.lastIndex - SCROLLED_ROWS)
        val screenful =
            list
                .fetchSemanticsNode()
                .size.height
                .toFloat()
        // More screenfuls than the rows left need: the list stops at its end, the last row clear of Add item.
        repeat(SCROLLS) { list.performSemanticsAction(SemanticsActions.ScrollBy) { scroll -> scroll(0f, screenful) } }
    }

    private fun waitForText(text: String) {
        try {
            compose.waitUntil(WAIT_MS) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }
        } catch (expected: ComposeTimeoutException) {
            val texts =
                compose
                    .onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
                    .fetchSemanticsNodes()
                    .map { it.config[SemanticsProperties.Text].joinToString("/") }
                    .filter { name -> name.none { it.isDigit() } }
                    .distinct()
                    .take(DUMP_TEXTS)
            val count = runCatching { serverItemCount() }
            val items = runCatching { serverItemIds().size }
            val typed =
                compose
                    .onAllNodes(hasSetTextAction(), useUnmergedTree = true)
                    .fetchSemanticsNodes()
                    .map { it.config.getOrNull(SemanticsProperties.EditableText)?.text }
            // The ui job cuts a message at 300 characters: the short facts come first, the texts last.
            throw AssertionError(
                "Timed out: \"$text\" | server items=${items.getOrNull()} " +
                    "itemCount=${count.getOrNull()} | typed=$typed | texts: $texts",
                expected,
            )
        }
    }

    /** Waits until [matcher]'s node holds the same window bounds for [STILL_READS] reads in a row, [STILL_MS] apart. */
    private fun awaitStill(matcher: SemanticsMatcher) {
        var last: Rect? = null
        var same = 0
        val deadline = SystemClock.uptimeMillis() + WAIT_MS
        while (same < STILL_READS && SystemClock.uptimeMillis() < deadline) {
            val bounds = compose.onNode(matcher).fetchSemanticsNode().boundsInWindow
            same = if (bounds == last) same + 1 else 0
            last = bounds
            SystemClock.sleep(STILL_MS)
        }
        assertTrue("the sheet's Add button never stood still: $last", same >= STILL_READS)
    }

    private fun progress(k: Int) = context.getString(R.string.lists_progress, k, ITEM_CAP)

    private fun assertNoCrash() {
        val log =
            runCatching {
                Runtime
                    .getRuntime()
                    .exec(arrayOf("logcat", "-b", "crash", "-d"))
                    .inputStream
                    .bufferedReader()
                    .readText()
            }.getOrDefault("")
        assertFalse("logcat has a fatal exception:\n${log.take(LOG_CHARS)}", "FATAL EXCEPTION" in log)
    }

    // --- the world -------------------------------------------------------------------------------------------

    private fun newUser(): String {
        val auth = FirebaseAuth.getInstance()
        val email = "cap-${UUID.randomUUID()}@example.com"
        Tasks.await(auth.createUserWithEmailAndPassword(email, PASSWORD), WAIT_S, TimeUnit.SECONDS)
        val user = checkNotNull(auth.currentUser)
        Tasks.await(user.sendEmailVerification(), WAIT_S, TimeUnit.SECONDS)
        AuthEmulator.openVerificationLink(AuthEmulator.oobCodes(email, "VERIFY_EMAIL").last())
        Tasks.await(user.reload(), WAIT_S, TimeUnit.SECONDS)
        Tasks.await(user.getIdToken(true), WAIT_S, TimeUnit.SECONDS)
        return user.uid
    }

    /** One REST write of the item document, with the fields of M2's item shape. */
    private fun write(
        item: ListItem,
        user: String,
        at: Instant,
    ): JSONObject {
        val fields = JSONObject()
        fields.put("name", string(item.name))
        fields.put("have", JSONObject().put("booleanValue", item.have))
        item.releaseYear?.let { fields.put("releaseYear", JSONObject().put("integerValue", it.toString())) }
        fields.put("createdBy", string(user))
        fields.put("updatedBy", string(user))
        fields.put("createdAt", JSONObject().put("timestampValue", at.toString()))
        fields.put("updatedAt", JSONObject().put("timestampValue", at.toString()))
        return JSONObject().put(
            "update",
            JSONObject().put("name", EmulatorRest.document("lists/$listId/items/${item.id}")).put("fields", fields),
        )
    }

    private fun string(value: String) = JSONObject().put("stringValue", value)

    /** A read that fails the test when the document is not there. */
    private fun get(path: String): JSONObject = EmulatorAdminReads.read(path, missingIsEmpty = false)

    private fun serverItemCount(): Int =
        get("lists/$listId")
            .getJSONObject("fields")
            .getJSONObject("itemCount")
            .getString("integerValue")
            .toInt()

    private fun serverHaveCount(): Int =
        get("lists/$listId")
            .getJSONObject("fields")
            .getJSONObject("haveCount")
            .getString("integerValue")
            .toInt()

    /** Every item document of the list as the server holds it, read past the rules. */
    private fun serverItems() = EmulatorAdminReads.documents("lists/$listId/items")

    private fun serverItemIds() = serverItems().map { it.getString("name").substringAfterLast('/') }

    private fun serverItemNames() =
        serverItems().map { it.getJSONObject("fields").getJSONObject("name").getString("stringValue") }

    private companion object {
        const val PASSWORD = "item-cap-1"
        const val LIST = "Big collection"
        const val ITEM_CAP = 2000
        const val BATCH = 400
        const val ID_LENGTH = 12
        const val ID_DIGITS = 4
        const val WAIT_S = 10L
        const val WAIT_MS = 15_000L
        const val LOAD_MS = 90_000L
        const val LOG_CHARS = 600
        const val DUMP_TEXTS = 14
        const val SCROLLED_ROWS = 30
        const val SCROLLS = 10
        const val STILL_READS = 5
        const val STILL_MS = 100L
        const val NEW = "One too many"

        // L12 by hand: lowest year first (an accent drops: Ábel is an A), no year last, å after ø after z.
        const val FIRST = "Ábel"
        const val LAST = "Åzzz"

        private val BASES =
            listOf("apple", "Zebra", "Émile", "æble", "Øl", "Ärlig", "banan", "Cæsar", "zoo", "ÅSE", "Éclair")

        /** 2,000 items: mixed case, accents and Danish letters, years from 1950, some without a year. */
        fun seededItems(): List<ListItem> {
            val at = Instant.EPOCH

            fun item(
                id: Int,
                name: String,
                year: Int?,
                have: Boolean,
            ) = ListItem("it" + id.toString().padStart(ID_DIGITS, '0'), name, have, year, null, null, at, at, null)
            val special =
                listOf(
                    item(0, FIRST, 1900, false),
                    item(1, "Zorro", 1900, false),
                    item(2, "Ørsted", null, false),
                    item(3, LAST, null, false),
                )
            val rest =
                (special.size until ITEM_CAP).map { i ->
                    item(i, "${BASES[i % BASES.size]} $i", if (i % 7 == 0) null else 1950 + i % 70, i % 3 == 0)
                }
            return (special + rest).also {
                val order = sortItems(ListKind.COLLECTION, it)
                check(order.first().name == FIRST && order.last().name == LAST) { "the seed is not in L12 order" }
            }
        }
    }
}
