package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.AggregateSource
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemDelete
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * M2-20 against the Auth and Firestore emulators (`ui` job) with the project's rules: tick, untick and delete as
 * M2-06's counted batches (PLAN 3.1 Items, 3.2), planned on the open list's copy. After each write the list's
 * `itemCount` and `haveCount` equal a recount of its items on the server (#207).
 */
@RunWith(AndroidJUnit4::class)
class CountedItemsEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }
    private val items by lazy { FirestoreItems(on.session, on.auth) { YEAR } }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    private suspend fun synced() {
        on.session
            .firestore()
            .waitForPendingWrites()
            .await()
    }

    private suspend fun MutableStateFlow<OpenList>.until(test: (OpenList.Open) -> Boolean) =
        withTimeout(WAIT_MS) { first { it is OpenList.Open && test(it) } }

    /** The stored counts are [counts], and so is a recount of the items on the server. */
    private suspend fun assertCountsEqualARecount(
        listId: String,
        vararg counts: Long,
    ) {
        val all = on.session.firestore().collection("lists/$listId/items")
        val recount = listOf(all, all.whereEqualTo("have", true)).map { it.count().get(AggregateSource.SERVER).await() }
        val list = on.read("lists/$listId")
        assertEquals(counts.toList(), recount.map { it.count })
        assertEquals(counts.toList(), listOf(list["itemCount"], list["haveCount"]))
    }

    @Test
    fun aTickAnUntickAndADeleteAreCountedAndAStateTheCopyHoldsSendsNothing() =
        on.emulatorTest {
            on.signIn("Ann")
            val listId = (lists.create(ListKind.COLLECTION, "Films") as ListCreation.Created).id
            val shown = MutableStateFlow<OpenList>(OpenList.Loading)
            val collector = launch { items.open(listId).collect { shown.value = it } }
            try {
                val id = (items.add(listId, ItemFields("Dune", 1984)) as ItemAdd.Added).id
                shown.until { it.items.size == 1 }
                assertEquals(ItemTick.Queued, items.setHave(listId, id, true))
                synced()
                val ticked = on.read("lists/$listId/items/$id").getTimestamp("updatedAt")
                assertEquals(id, on.read("lists/$listId")["countedItem"])
                assertCountsEqualARecount(listId, 1, 1)
                assertEquals(ItemTick.Queued, items.setHave(listId, id, true)) // the copy holds it: nothing is sent
                synced()
                assertEquals(ticked, on.read("lists/$listId/items/$id").getTimestamp("updatedAt"))
                assertEquals(ItemTick.Queued, items.setHave(listId, id, false))
                assertEquals(ItemTick.Queued, items.setHave(listId, id, true))
                synced()
                assertCountsEqualARecount(listId, 1, 1)
                // The delete answers the item as the copy held it, for the Undo (M2-20.3).
                val deleted = (items.delete(listId, id) as ItemDelete.Deleted).item
                assertEquals(listOf("Dune", true, 1984), listOf(deleted.name, deleted.have, deleted.releaseYear))
                shown.until { it.items.isEmpty() }
                assertEquals(ItemTick.Removed, items.setHave(listId, id, false))
                assertEquals(ItemDelete.Removed, items.delete(listId, id))
                synced()
                assertFalse(on.read("lists/$listId/items/$id").exists())
                assertCountsEqualARecount(listId, 0, 0)
                assertEquals(ItemTick.Failed, items.setHave("noSuchList0000000000", id, true))
                assertEquals(ItemDelete.Failed, items.delete("noSuchList0000000000", id))
            } finally {
                collector.cancel()
            }
        }

    private companion object {
        const val YEAR = 2026
        const val WAIT_MS = 10_000L
    }
}
