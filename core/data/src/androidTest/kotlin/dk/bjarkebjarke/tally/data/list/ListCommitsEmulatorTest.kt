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
import dk.bjarkebjarke.tally.domain.list.ListSchema
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-128.2 SYNC-02.5 SYNC-02.6 LIST-01.8
// trace: M2-128

/**
 * D-04 on the emulators, as [QueuedWritesRulesEmulatorTest] for items: Ann creates and renames lists offline, rules
 * made stricter ([FirebaseEmulator.loadShortListNameRules]) are deployed meanwhile and she comes back online. A new
 * list or a rename they deny is sent once more, then dropped and told of once, on the denials the items use.
 */
@RunWith(AndroidJUnit4::class)
class ListCommitsEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val kinds = Channel<DeniedWrite>(Channel.UNLIMITED)
    private val told = mutableListOf<ItemDenial>()
    private val lists by lazy {
        val commits = ListCommits(on.session, on.auth, { kinds.trySend(it) })
        FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth), commits) {}
    }
    private val db get() = on.session.firestore()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    @Test
    fun aRenameAndANewListTheStricterRulesDenyAreSentOnceMoreThenDroppedAndToldOfOnceEach() =
        offline { id ->
            assertEquals(ListRename.Renamed, lists.rename(id, LONG))
            val new = create(LONG)
            assertEquals(List(4) { DeniedWrite.Rejected }, online(4))
            val dropped = listOf(id, new).map { ItemDenial(it, null, DeniedWrite.Rejected) }
            assertEquals(dropped.sortedBy { it.listId }, told.sortedBy { it.listId }) // once each, in any order
            assertEquals(mapOf(id to "Food"), names { it == mapOf(id to "Food") })
        }

    // The rename was denied with the create, as its list was not there: the create sent again carries its name.
    @Test
    fun aDeniedNewListRenamedSinceIsSentAgainUnderItsLastNameAndLandsUntold() =
        offline { id ->
            val new = create(LONG)
            assertEquals(ListRename.Renamed, lists.rename(new, "Films"))
            val kinds = online(2) // Benign: the rename read back once the create landed, or that create sent twice
            val quiet = setOf(DeniedWrite.Superseded, DeniedWrite.Benign)
            assertEquals("$kinds", listOf(DeniedWrite.Rejected), kinds - quiet)
            assertEquals(emptyList<ItemDenial>(), told)
            assertEquals("Films", on.read("lists/$new").getString("name"))
            assertEquals(mapOf(id to "Food", new to "Films"), names { it.size == 2 })
        }

    @Test // the new list and the later name are allowed: they land untold
    fun aRenameRenamedAgainSinceIsNotSentAgainOverTheLaterName() =
        offline { id ->
            val new = create("Films")
            assertEquals(ListRename.Renamed, lists.rename(id, LONG))
            assertEquals(ListRename.Renamed, lists.rename(id, "Groceries"))
            assertEquals(listOf(DeniedWrite.Superseded), online(1))
            assertEquals(emptyList<ItemDenial>(), told)
            assertEquals("Groceries", on.read("lists/$id").getString("name"))
            assertEquals("Films", on.read("lists/$new").getString("name"))
        }

    @Test
    fun aDeniedNewListDeletedSinceIsNeitherSentAgainNorToldOf() =
        offline {
            val new = create(LONG)
            coroutineScope {
                launch(start = CoroutineStart.UNDISPATCHED) { lists.delete(new) } // it waits for the answer to its flag
                names { new !in it }
                assertEquals(listOf(DeniedWrite.Superseded), online(1))
            }
            assertEquals(emptyList<ItemDenial>(), told)
        }

    @Test
    fun aRenameOfAListAnotherPhoneIsDeletingTellsOfTheLostList() =
        deniedOnceAfter("deleting" to JSONObject().put("booleanValue", true), DeniedWrite.AccessLost)

    // LIST-01.8: a newer app raised the list's version meanwhile, so the rename is not sent again.
    @Test
    fun aRenameDeniedOnAListANewerAppWroteIsNotSentAgainButToldOf() =
        deniedOnceAfter("schemaVersion" to int(ListSchema.KNOWN_VERSION + 1), DeniedWrite.Rejected)

    /** Ann's rename offline is denied once and told of as [kind] when [change] of the list was made meanwhile. */
    private fun deniedOnceAfter(
        change: Pair<String, JSONObject>,
        kind: DeniedWrite,
    ) = offline { id ->
        assertEquals(ListRename.Renamed, lists.rename(id, LONG))
        EmulatorRest.commitAsAdmin(update("lists/$id", change))
        assertEquals(listOf(kind), online(1))
        assertEquals(listOf(ItemDenial(id, null, kind)), told)
    }

    private suspend fun create(name: String) = (lists.create(ListKind.PLAIN, name) as ListCreation.Created).id

    /** The overview's lists, id to name, once [until] holds. */
    private suspend fun names(until: (Map<String, String>) -> Boolean): Map<String, String> =
        withTimeout(WAIT_MS) {
            val shown = lists.overview().filterNotNull().map { (all) -> all.associate { it.id to it.name } }
            shown.first(until)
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
            block(id) // a failure cancels the job too
            job.cancel()
        }

    /** Back online under the stricter rules: what the denials, at least [count], were classified as till none came. */
    private suspend fun online(count: Int): List<DeniedWrite> {
        FirebaseEmulator.loadShortListNameRules()
        try {
            db.enableNetwork().await()
            db.waitForPendingWrites().await()
            val got = withTimeout(WAIT_MS) { MutableList(count) { kinds.receive() } }
            db.waitForPendingWrites().await()
            while (true) got += withTimeoutOrNull(QUIET_MS) { kinds.receive() } ?: return got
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
