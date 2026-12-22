package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Year
import java.time.ZoneOffset

// trace: M2-79.1
// trace: M2-79 SYNC-02.6

/**
 * M2-79 (docs/TESTING.md section 10, V4) on the emulators: Ann queues writes offline on her list shared with her
 * household, rules made stricter are deployed meanwhile ([FirebaseEmulator.loadShortItemNameRules]: item names of at
 * most 20 code points) and she comes back online. A write they deny is classified Rejected by M2-06's DeniedWrite,
 * resent once, denied again and dropped, and told of once on Items.denials, which the open list shows (SYNC-02); her
 * copy then equals the server. The project's rules are put back in a finally block: the suite shares the emulator (F4).
 */
@RunWith(AndroidJUnit4::class)
class QueuedWritesRulesEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }
    private val kinds = Channel<DeniedWrite>(Channel.UNLIMITED)
    private val items by lazy {
        FirestoreItems(
            on.session,
            on.auth,
            { Year.now(ZoneOffset.UTC).value },
            FirestoreFormerMembers(on.session, on.auth),
        ) {
            kinds.trySend(it)
        }
    }
    private val open = MutableStateFlow<OpenList>(OpenList.Loading)
    private val told = MutableStateFlow<List<ItemDenial>>(emptyList())
    private val db get() = on.session.firestore()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    @Test
    fun aRenameAndAnAddTheStricterRulesDenyAreResentOnceThenDroppedAndToldOfOnceEach() =
        onSharedList { listId, milk ->
            assertEquals(ItemSave.Saved, items.save(listId, milk, ItemFields(LONG_NAME), false))
            val add = (items.add(listId, ItemFields(LONG_NAME)) as ItemAdd.Added).id
            online {
                // Rejected (not Benign, Stale nor ItemRemoved), each resent once and denied again: four answers.
                classified(*Array(4) { DeniedWrite.Rejected })
            }
            val dropped = listOf(milk.id, add).map { ItemDenial(listId, it, DeniedWrite.Rejected) }
            assertEquals(dropped.toSet(), told.value.toSet())
            assertEquals(2, told.value.size) // once each
            assertCopyEqualsServer(listId)
            withTimeout(WAIT_MS) {
                open.first {
                    it.shown().map { item -> item.id to item.name } ==
                        listOf(milk.id to "Milk")
                }
            }
            on.assertCountsEqualARecount(listId, 1, 0)
        }

    // R1-01: a later tick of the item does not supersede the rename; the rename is still told of.
    @Test
    fun aRenameSavedWithATickIsToldOfWhileTheTickLands() =
        onSharedList { listId, milk ->
            assertEquals(ItemSave.Saved, items.save(listId, milk, ItemFields(LONG_NAME), true))
            online { classifiedWithBenignTick(DeniedWrite.Rejected, DeniedWrite.Rejected) }
            assertEquals(listOf(ItemDenial(listId, milk.id, DeniedWrite.Rejected)), told.value)
            val server = on.read("lists/$listId/items/${milk.id}")
            assertEquals(listOf<Any?>("Milk", true), listOf(server.getString("name"), server.getBoolean("have")))
            assertCopyEqualsServer(listId)
            on.assertCountsEqualARecount(listId, 1, 1)
        }

    // S1-01: a rename this phone renamed again since is not resent over the later name, nor told of.
    @Test
    fun aRenameRenamedAgainSinceIsNotResentOverTheLaterName() =
        onSharedList { listId, milk ->
            assertEquals(ItemSave.Saved, items.save(listId, milk, ItemFields(LONG_NAME), false))
            assertEquals(ItemSave.Saved, items.save(listId, milk.copy(name = LONG_NAME), ItemFields("Oat milk"), true))
            online { classifiedWithBenignTick(DeniedWrite.Superseded) }
            assertEquals(emptyList<ItemDenial>(), told.value)
            val server = on.read("lists/$listId/items/${milk.id}")
            assertEquals(listOf<Any?>("Oat milk", true), listOf(server.getString("name"), server.getBoolean("have")))
            assertCopyEqualsServer(listId)
        }

    // R2-01, S2-01: an edit whose name was edited again since is resent with its year only, so the later name stays.
    @Test
    fun aRejectedEditPartlyEditedAgainSinceIsResentWithTheRestOnly() =
        onSharedList(ListKind.COLLECTION) { listId, milk ->
            assertEquals(ItemSave.Saved, items.save(listId, milk, ItemFields(LONG_NAME, YEAR), false))
            val renamed = milk.copy(name = LONG_NAME, releaseYear = YEAR)
            assertEquals(ItemSave.Saved, items.save(listId, renamed, ItemFields("Oat milk", YEAR), false))
            online { classified(DeniedWrite.Rejected) } // the resend writes the year alone and lands
            assertEquals(emptyList<ItemDenial>(), told.value)
            val server = on.read("lists/$listId/items/${milk.id}")
            assertEquals(
                listOf<Any?>("Oat milk", YEAR.toLong()),
                listOf(server.getString("name"), server.getLong("releaseYear")),
            )
            assertCopyEqualsServer(listId)
        }

    @Test
    fun aTickAndAnAddTheStricterRulesStillAllowLandUntold() =
        onSharedList { listId, milk ->
            assertEquals(ItemTick.Queued, items.setHave(listId, milk.id, true))
            val add = (items.add(listId, ItemFields("Eggs")) as ItemAdd.Added).id
            online { classified() }
            assertEquals(true, on.read("lists/$listId/items/${milk.id}").getBoolean("have"))
            assertEquals("Eggs", on.read("lists/$listId/items/$add").getString("name"))
            assertEquals(emptyList<ItemDenial>(), told.value)
            assertCopyEqualsServer(listId)
            on.assertCountsEqualARecount(listId, 2, 1)
        }

    @Test
    fun aRenameDeniedOnAListBeingDeletedTellsOfTheLostListNotOfADroppedChange() =
        onSharedList { listId, milk ->
            assertEquals(ItemSave.Saved, items.save(listId, milk, ItemFields(LONG_NAME), false))
            // Another phone started Delete list (M2.md L4) meanwhile: the lost list is told of, though the rules deny
            // the rename's name too.
            EmulatorRest.commitAsAdmin(update("lists/$listId", "deleting" to JSONObject().put("booleanValue", true)))
            online { classified(DeniedWrite.AccessLost) }
            assertEquals(listOf(ItemDenial(listId, milk.id, DeniedWrite.AccessLost)), told.value) // SYNC-02.4
        }

    /**
     * [block] with Ann offline on her new [kind] list, shared with Home, her household, holding one item, Milk,
     * which it is given; open, and its denials collected into [told].
     */
    private fun onSharedList(
        kind: ListKind = ListKind.PLAIN,
        block: suspend (listId: String, milk: ListItem) -> Unit,
    ) = on.emulatorTest {
        on.signIn("Ann")
        on.member(on.households.create("Home"))
        val listId = (lists.create(kind, "Groceries") as ListCreation.Created).id
        db.waitForPendingWrites().await() // share reads the list from the server
        assertEquals(ListSharing.Done, lists.share(listId))
        val jobs =
            listOf(
                launch(start = CoroutineStart.UNDISPATCHED) { items.denials.collect { told.value += it } },
                launch { items.open(listId).collect { open.value = it } },
            )
        try {
            withTimeout(WAIT_MS) { open.first { it is OpenList.Open } } // an add plans on the open list's copy
            val id = (items.add(listId, ItemFields("Milk")) as ItemAdd.Added).id
            db.waitForPendingWrites().await()
            val milk = withTimeout(WAIT_MS) { open.first { it.shown().any { item -> item.id == id } } }
            db.disableNetwork().await()
            block(listId, milk.shown().single())
        } finally {
            jobs.forEach(Job::cancel)
        }
    }

    /** Back online under the stricter rules: [block] once every queued write was answered, then the project's rules. */
    private suspend fun online(block: suspend () -> Unit) {
        FirebaseEmulator.loadShortItemNameRules()
        try {
            db.enableNetwork().await()
            db.waitForPendingWrites().await()
            block()
        } finally {
            FirebaseEmulator.restoreProjectRules()
        }
    }

    /**
     * The denials were classified as [expected] (any order) and the resends answered, with none more for [QUIET_MS]:
     * long enough for a further denial's read-back, so a second resend would show.
     */
    private suspend fun classified(vararg expected: DeniedWrite) {
        val got = withTimeout(WAIT_MS) { expected.map { kinds.receive() } }
        assertEquals(expected.sorted(), got.sorted())
        db.waitForPendingWrites().await()
        assertNull(withTimeoutOrNull(QUIET_MS) { kinds.receive() })
    }

    /**
     * [classified] for a save that ticks too (#1200): the SDK pipelines the rename and the tick on one write stream, so
     * when the tick is committed before the rename's denial closes it, the tick is sent again and denied, and the
     * server holds what it wanted: a [DeniedWrite.Benign] answer, not resent nor told of, that may or may not come,
     * and at most once, as there is one tick. Every other answer must be [expected] (any order), and none more for [QUIET_MS].
     */
    private suspend fun classifiedWithBenignTick(vararg expected: DeniedWrite) {
        val got =
            withTimeout(WAIT_MS) {
                buildList {
                    while (count { it != DeniedWrite.Benign } < expected.size) add(kinds.receive())
                }
            }
        assertEquals(expected.sorted(), got.filter { it != DeniedWrite.Benign }.sorted())
        db.waitForPendingWrites().await()
        var benign = got.count { it == DeniedWrite.Benign }
        var more = withTimeoutOrNull(QUIET_MS) { kinds.receive() }
        if (more == DeniedWrite.Benign) {
            benign++
            more = withTimeoutOrNull(QUIET_MS) { kinds.receive() }
        }
        assertNull(more)
        assertTrue("one tick was answered Benign $benign times", benign <= 1)
    }

    /** The phone's copy of the list and its items, with no unsent write left, holds what the server holds. */
    private suspend fun assertCopyEqualsServer(listId: String) {
        val cached = db.document("lists/$listId").get(Source.CACHE).await()
        val cachedItems = db.collection("lists/$listId/items").get(Source.CACHE).await()
        assertEquals(false, cached.metadata.hasPendingWrites())
        val server = on.read("lists/$listId")
        val serverItems = db.collection("lists/$listId/items").get(Source.SERVER).await()
        assertEquals(server.data, cached.data)
        assertEquals(
            serverItems.documents.associate { it.id to it.data },
            cachedItems.documents.associate {
                it.id to
                    it.data
            },
        )
    }

    private fun OpenList.shown(): List<ListItem> = (this as? OpenList.Open)?.items.orEmpty()

    private companion object {
        const val WAIT_MS = 10_000L
        const val QUIET_MS = 3_000L
        const val YEAR = 2001
        val LONG_NAME = "M".repeat(FirebaseEmulator.SHORT_ITEM_NAME + 1) // a name only the stricter rules deny
    }
}
