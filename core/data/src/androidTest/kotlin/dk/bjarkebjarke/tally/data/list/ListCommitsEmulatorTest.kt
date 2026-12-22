package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListRename
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-128 SYNC-02.4 SYNC-02.5 SYNC-02.6

/**
 * D-04 (M2-128) on the emulators, as [QueuedWritesRulesEmulatorTest] for items: Ann creates and renames lists offline,
 * rules made stricter ([FirebaseEmulator.loadShortListNameRules]) are deployed meanwhile and she comes back online. A
 * new list or a rename they deny is sent once more, then dropped and told of once, on the denials the items use.
 */
@RunWith(AndroidJUnit4::class)
class ListCommitsEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val kinds = Channel<DeniedWrite>(Channel.UNLIMITED)
    private val told = mutableListOf<ItemDenial>()
    private val lists by lazy {
        FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth), { kinds.trySend(it) }) {}
    }
    private val db get() = on.session.firestore()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    @Test
    fun aRenameTheStricterRulesDenyIsSentOnceMoreThenDroppedAndToldOfOnce() =
        offline { id ->
            assertEquals(ListRename.Renamed, lists.rename(id, LONG))
            assertEquals(listOf(DeniedWrite.Rejected, DeniedWrite.Rejected), online(2))
            assertEquals(listOf(ItemDenial(id, null, DeniedWrite.Rejected)), told)
            assertEquals("Food", on.read("lists/$id").getString("name"))
        }

    @Test
    fun aNewListTheStricterRulesDenyIsSentOnceMoreThenDroppedAndToldOfOnce() =
        offline { id ->
            val new = create(LONG)
            assertEquals(listOf(DeniedWrite.Rejected, DeniedWrite.Rejected), online(2))
            assertEquals(listOf(ItemDenial(new, null, DeniedWrite.Rejected)), told)
            assertEquals(listOf(id), names { it.isNotEmpty() }.keys.toList())
        }

    // The rename was denied with the create, as its list was not there: the create sent again carries its name.
    @Test
    fun aDeniedNewListRenamedSinceIsSentAgainUnderItsLastNameAndLandsUntold() =
        offline { id ->
            val new = create(LONG)
            assertEquals(ListRename.Renamed, lists.rename(new, "Films"))
            val kinds = online(2) // the rename's read-back may come after the create landed: Benign then
            val quiet = setOf(DeniedWrite.Superseded, DeniedWrite.Benign)
            assertEquals("$kinds", listOf(DeniedWrite.Rejected), kinds - quiet)
            assertEquals(emptyList<ItemDenial>(), told)
            assertEquals("Films", on.read("lists/$new").getString("name"))
            assertEquals(mapOf(id to "Food", new to "Films"), names { it.size == 2 })
        }

    @Test
    fun aRenameRenamedAgainSinceIsNotSentAgainOverTheLaterName() =
        offline { id ->
            assertEquals(ListRename.Renamed, lists.rename(id, LONG))
            assertEquals(ListRename.Renamed, lists.rename(id, "Groceries"))
            assertEquals(listOf(DeniedWrite.Superseded), online(1))
            assertEquals(emptyList<ItemDenial>(), told)
            assertEquals("Groceries", on.read("lists/$id").getString("name"))
        }

    @Test
    fun aRenameOfAListAnotherPhoneIsDeletingTellsOfTheLostList() =
        offline { id ->
            assertEquals(ListRename.Renamed, lists.rename(id, LONG))
            EmulatorRest.commitAsAdmin(update("lists/$id", "deleting" to JSONObject().put("booleanValue", true)))
            assertEquals(listOf(DeniedWrite.AccessLost), online(1))
            assertEquals(listOf(ItemDenial(id, null, DeniedWrite.AccessLost)), told)
        }

    @Test
    fun aNewListAndARenameTheStricterRulesAllowLandUntold() =
        offline { id ->
            val new = create("Films")
            assertEquals(ListRename.Renamed, lists.rename(id, "Groceries"))
            assertEquals(emptyList<DeniedWrite>(), online(0))
            assertEquals(emptyList<ItemDenial>(), told)
            assertEquals(mapOf(id to "Groceries", new to "Films"), names { it.size == 2 })
        }

    private suspend fun create(name: String) = (lists.create(ListKind.PLAIN, name) as ListCreation.Created).id

    /** The overview's lists, id to name, once [until] holds. */
    private suspend fun names(until: (Map<String, String>) -> Boolean): Map<String, String> =
        withTimeout(WAIT_MS) {
            var seen = emptyMap<String, String>()
            lists.overview().first { all ->
                seen = all.associate { it.id to it.name }
                until(seen)
            }
            seen
        }

    /** [block] with Ann offline and her list Food, which the server holds; its denials collected into [told]. */
    private fun offline(block: suspend (id: String) -> Unit) =
        on.emulatorTest {
            on.signIn("Ann")
            val id = create("Food")
            db.waitForPendingWrites().await()
            names { it[id] == "Food" } // in the phone's copy, for the rename
            val job = launch(start = CoroutineStart.UNDISPATCHED) { on.session.told.collect { told += it } }
            db.disableNetwork().await()
            try {
                block(id)
            } finally {
                job.cancel()
            }
        }

    /** Back online under the stricter rules: what the [count] denials that come, and no more, were classified as. */
    private suspend fun online(count: Int): List<DeniedWrite> {
        FirebaseEmulator.loadShortListNameRules()
        try {
            db.enableNetwork().await()
            db.waitForPendingWrites().await()
            val got = withTimeout(WAIT_MS) { List(count) { kinds.receive() } }
            db.waitForPendingWrites().await()
            assertNull(withTimeoutOrNull(QUIET_MS) { kinds.receive() })
            return got
        } finally {
            FirebaseEmulator.restoreProjectRules()
        }
    }

    private companion object {
        const val WAIT_MS = 10_000L
        const val QUIET_MS = 3_000L
        val LONG = "M".repeat(FirebaseEmulator.SHORT_ITEM_NAME + 1) // a name only the stricter rules deny
    }
}
