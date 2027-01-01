package dk.bjarkebjarke.tally

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dk.bjarkebjarke.tally.data.list.FirestoreItemOrders
import dk.bjarkebjarke.tally.data.list.FirestoreItems
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.OpenOrder
import dk.bjarkebjarke.tally.domain.list.OrderChoice
import dk.bjarkebjarke.tally.testing.android.AuthEmulator
import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Date
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * M2-36 (M2.md L16, SYNC-02): two clients of one household at once. Client B is the app on the emulator, on the
 * M2-50.3 harness, with the open list on screen; client A is a second FirebaseApp (own Auth user, Firestore copy and
 * write queue) using the same data layer. Only the concurrent case is asserted here: the sequential two-user journey
 * through the screens is M2-51 and M2-52.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class TwoClientSyncTest {
    @get:Rule(order = 0)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val scope = CoroutineScope(SupervisorJob())
    private val shownByA = MutableStateFlow<OpenList>(OpenList.Loading)
    private var pointed: FirebaseFirestore? = null
    private var scenario: ActivityScenario<MainActivity>? = null

    private val appA: FirebaseApp by lazy {
        FirebaseApp.getApps(context).firstOrNull { it.name == APP_A }
            ?: FirebaseApp.initializeApp(context, FirebaseApp.getInstance().options, APP_A)
    }
    private val authA: FirebaseAuth by lazy {
        FirebaseAuth.getInstance(appA).also { it.useEmulator(EmulatorRest.HOST, EmulatorRest.AUTH_PORT) }
    }
    private val sessionA = FirestoreSession { firestoreA() }
    private val itemsA by lazy { FirestoreItems(sessionA, authA) }
    private val ordersA by lazy { FirestoreItemOrders(sessionA, authA) }

    /** The id of the household's list and of its two items, seeded by [seedHousehold]. */
    private lateinit var listId: String
    private lateinit var alien: String
    private lateinit var heat: String

    /** P15: ATF checks (touch target size, contrast, labels) run before every action of every test in this class. */
    @Before
    fun enableChecks() = compose.enableAccessibilityChecks()

    @Before
    fun requireEmulators() = EmulatorRest.requireRunning()

    @After
    fun tearDown() {
        scenario?.close()
        scope.cancel()
        runCatching { runBlocking { sessionA.clear() } }
        authA.signOut()
        FirebaseAuth.getInstance().signOut()
    }

    @Test
    fun aTickAndARenameOnAnotherClientShowOnTheOpenListWithinTenSeconds() {
        startBOnTheOpenList()
        // Before A acts, B shows the seeded item unticked: the waits below need A's write to change it.
        compose.onNodeWithText(ALIEN).assertExists()
        compose.onNodeWithContentDescription(haveIt(ALIEN)).assertIsOff()

        openOnA()
        runBlocking { itemsA.setHave(listId, alien, true) }
        val ticked = untilOnA { open -> open.items.single { it.id == alien }.have }.items.single { it.id == alien }
        runBlocking { itemsA.save(listId, ticked, ItemFields(RENAMED, ticked.releaseYear), true) }

        waitOnB("the renamed item") { compose.onAllNodes(hasText(RENAMED)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription(haveIt(RENAMED)).assertIsOn()
        compose.onNodeWithText(HEAT).assertExists() // the item A did not touch is still there
        compose.onNodeWithContentDescription(haveIt(HEAT)).assertIsOff()
        assertTrue(
            "the old name is gone from B's screen",
            compose.onAllNodes(hasText(ALIEN)).fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun aChangeOnBWhileAIsOfflineReachesAAfterEnableNetwork() {
        startBOnTheOpenList()
        openOnA()
        Tasks.await(firestoreA().disableNetwork(), WAIT_S, TimeUnit.SECONDS)

        compose.onNodeWithContentDescription(haveIt(HEAT)).performClick()
        waitOnB("B's tick on the server") { serverHave(heat) } // B's tick reached the server

        // A is offline: its copy still holds Heat unticked, so the catch-up below is not already there.
        assertFalse("A's offline copy must not see B's tick yet", haveOnA(heat))

        Tasks.await(firestoreA().enableNetwork(), WAIT_S, TimeUnit.SECONDS)
        untilOnA { state -> state.items.single { it.id == heat }.have }
        assertTrue(haveOnA(heat))
    }

    // trace: M2-270.9.2 ITEM-08.5
    @Test
    fun aMoveUpOnBIsSeenByA() {
        startBOnTheOpenList()
        val onA = openOnA() // A holds the list and both items, so it can start My order
        assertEquals(OrderChoice.Queued, runBlocking { ordersA.choose(listId, ItemOrder.HAND) })

        val handle = context.getString(R.string.open_list_move_handle, HEAT)
        waitOnB("the handles of My order") {
            compose.onAllNodes(hasContentDescription(handle)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription(handle).performClick() // Heat is second, after the older Alien
        compose.onNodeWithText(context.getString(R.string.open_list_move_up)).performClick()

        val seen =
            runBlocking {
                withTimeout(WAIT_MS) {
                    ordersA.open(listId).first { it is OpenOrder.ByHand && namesByHand(it, onA).first() == HEAT }
                }
            }
        assertEquals(listOf(HEAT, ALIEN), namesByHand(seen as OpenOrder.ByHand, onA))
    }

    private fun namesByHand(
        order: OpenOrder.ByHand,
        open: OpenList.Open,
    ) = order.order.sort(open.items).map { it.name }

    // --- client B: the app -------------------------------------------------------------------------------------

    private fun startBOnTheOpenList() {
        val a = newUser(authA, "a")
        val b = newUser(FirebaseAuth.getInstance(), "b")
        seedHousehold(a, b)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        waitOnB(
            "the shared list on B's Lists screen",
        ) { compose.onAllNodes(hasText(LIST)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(LIST).performClick()
        waitOnB(
            "the seeded item on B's open list",
        ) { compose.onAllNodes(hasText(ALIEN)).fetchSemanticsNodes().isNotEmpty() }
        // Assertions run no accessibility check; only actions do, so run them on the whole open list.
        compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()
    }

    /**
     * Waits for [condition] on B. A timeout fails with B's texts, the activity state, what A reads of the same list
     * under the same rules and B's screen tree, so a ui run names the cause (R1-01 of PR 938, bug #945).
     */
    private fun waitOnB(
        what: String,
        condition: () -> Boolean,
    ) {
        try {
            compose.waitUntil(WAIT_MS, condition)
        } catch (expected: ComposeTimeoutException) {
            val a =
                runCatching {
                    runBlocking {
                        withTimeout(
                            DIAGNOSE_MS,
                        ) { itemsA.open(listId).first { it !is OpenList.Loading } }
                    }
                }
            val texts =
                compose
                    .onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
                    .fetchSemanticsNodes()
                    .map { it.config[SemanticsProperties.Text].joinToString("/") }
            val state = scenario?.state
            val tree = runCatching { compose.onRoot(useUnmergedTree = true).printToString(DUMP_DEPTH) }
            throw AssertionError(
                // The ui job cuts a message at 300 characters: what fits there comes first, the long tree last.
                "Timed out: $what. B texts: $texts | activity: $state | A reads: ${short(a.getOrNull())}\n" +
                    "B's screen: ${tree.getOrNull()}",
                expected,
            )
        }
    }

    private fun short(read: OpenList?): String =
        when (read) {
            null -> "nothing"
            is OpenList.Open -> "${read.items.size} items"
            else -> read.toString()
        }

    private fun haveIt(name: String) = context.getString(R.string.open_list_have_it, name)

    // --- client A: a second FirebaseApp ------------------------------------------------------------------------

    /** A's Firestore, pointed at the emulator once per instance (a sign-out or clear makes a new one). */
    @Synchronized
    private fun firestoreA(): FirebaseFirestore {
        val instance = FirebaseFirestore.getInstance(appA)
        if (instance !== pointed) {
            instance.useEmulator(EmulatorRest.HOST, EmulatorRest.FIRESTORE_PORT)
            pointed = instance
        }
        return instance
    }

    /** A's open list, held as the screen holds it, until it shows the list with its items. */
    private fun openOnA(): OpenList.Open {
        scope.launch { itemsA.open(listId).collect { shownByA.value = it } }
        return untilOnA { it.items.size == 2 }
    }

    private fun haveOnA(itemId: String) = ((shownByA.value as OpenList.Open).items.single { it.id == itemId }).have

    private fun untilOnA(test: (OpenList.Open) -> Boolean): OpenList.Open =
        runBlocking {
            withTimeout(WAIT_MS) { shownByA.first { it is OpenList.Open && test(it) } as OpenList.Open }
        }

    // --- the world: two verified users in one household, one shared list -------------------------------------

    /** Creates a verified email-and-password user on [auth], which stays signed in. */
    private fun newUser(
        auth: FirebaseAuth,
        name: String,
    ): String {
        val email = "$name-${UUID.randomUUID()}@example.com"
        Tasks.await(auth.createUserWithEmailAndPassword(email, PASSWORD), WAIT_S, TimeUnit.SECONDS)
        val user = checkNotNull(auth.currentUser)
        Tasks.await(user.sendEmailVerification(), WAIT_S, TimeUnit.SECONDS)
        AuthEmulator.openVerificationLink(AuthEmulator.oobCodes(email, "VERIFY_EMAIL").last())
        Tasks.await(user.reload(), WAIT_S, TimeUnit.SECONDS)
        Tasks.await(user.getIdToken(true), WAIT_S, TimeUnit.SECONDS)
        return user.uid
    }

    /** 20 letters and digits, as the app's ids are: the rules refuse any other in a list's order. */
    private fun newItemId() =
        UUID
            .randomUUID()
            .toString()
            .replace("-", "")
            .take(ITEM_ID_LENGTH)

    /** Past the rules (the emulator's admin access): the household of [a] and [b] and its list with two items. */
    private fun seedHousehold(
        a: String,
        b: String,
    ) {
        val household = "hh${UUID.randomUUID().toString().take(ID_LENGTH)}"
        listId = "li${UUID.randomUUID().toString().take(ID_LENGTH)}"
        alien = newItemId()
        heat = newItemId()
        val now = Date()
        EmulatorRest.seedFields("users/$a", mapOf("householdId" to household, "name" to "Ann"))
        EmulatorRest.seedFields("users/$b", mapOf("householdId" to household, "name" to "Ben"))
        EmulatorRest.seedFields(
            "households/$household",
            mapOf("name" to "Home", "createdBy" to a, "createdAt" to now, "ownerUid" to a, "deleted" to false),
        )
        EmulatorRest.seedFields(
            "households/$household/members/$a",
            mapOf("role" to "owner", "displayName" to "Ann", "joinedAt" to now),
        )
        EmulatorRest.seedFields(
            "households/$household/members/$b",
            mapOf("role" to "member", "displayName" to "Ben", "joinedAt" to now),
        )
        EmulatorRest.seedFields(
            "lists/$listId",
            mapOf(
                "kind" to "COLLECTION",
                "name" to LIST,
                "createdBy" to a,
                "sharedWith" to household,
                "schemaVersion" to 1,
                "createdAt" to now,
                "updatedAt" to now,
                "itemCount" to 2,
                "haveCount" to 0,
            ),
        )
        listOf(Triple(alien, ALIEN, 1979), Triple(heat, HEAT, 1995)).forEach { (id, name, year) ->
            EmulatorRest.seedFields(
                "lists/$listId/items/$id",
                mapOf(
                    "name" to name,
                    "have" to false,
                    "releaseYear" to year,
                    "createdBy" to a,
                    "createdAt" to now,
                    "updatedAt" to now,
                    "updatedBy" to a,
                ),
            )
        }
    }

    /** Whether the server holds [itemId] as had, read as an administrator. */
    private fun serverHave(itemId: String): Boolean {
        val document = EmulatorAdminReads.read("lists/$listId/items/$itemId", missingIsEmpty = false)
        return document.getJSONObject("fields").getJSONObject("have").getBoolean("booleanValue")
    }

    private companion object {
        const val PASSWORD = "two-client-1"
        const val APP_A = "clientA"
        const val LIST = "Films"
        const val ALIEN = "Alien"
        const val HEAT = "Heat"
        const val RENAMED = "Aliens"
        const val ID_LENGTH = 12
        const val ITEM_ID_LENGTH = 20
        const val WAIT_S = 10L
        const val WAIT_MS = 10_000L

        const val DIAGNOSE_MS = 5_000L
        const val DUMP_DEPTH = 40
    }
}
