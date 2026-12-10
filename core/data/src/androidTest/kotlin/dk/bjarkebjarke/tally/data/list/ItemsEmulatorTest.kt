package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.YearsError
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemInputError
import dk.bjarkebjarke.tally.domain.list.ItemNotice
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * M2-19 against the Auth and Firestore emulators (`ui` job) with the project's rules: [FirestoreItems]' open list,
 * counted add and split save (PLAN 3.1 Items), an offline edit racing another phone's delete (PLAN 3.2), access lost
 * and unsent changes (M2.md L19), with the users of [HouseholdsEmulatorTest].
 */
@RunWith(AndroidJUnit4::class)
class ItemsEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }
    private val items by lazy { FirestoreItems(on.session, on.auth) { YEAR } }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    /** [block] with [listId] open, as the screen holds it; [shown] is what the open list shows. */
    private fun withOpen(
        kind: ListKind = ListKind.COLLECTION,
        block: suspend CoroutineScope.(listId: String, shown: MutableStateFlow<OpenList>) -> Unit,
    ) = on.emulatorTest {
        on.signIn("Ann")
        val listId = (lists.create(kind, "Films") as ListCreation.Created).id
        val shown = MutableStateFlow<OpenList>(OpenList.Loading)
        val collector = launch { items.open(listId).collect { shown.value = it } }
        try {
            block(listId, shown)
        } finally {
            collector.cancel()
        }
    }

    private suspend fun MutableStateFlow<OpenList>.until(test: (OpenList) -> Boolean) =
        withTimeout(WAIT_MS) { first(test) }

    private suspend fun synced() =
        on.session
            .firestore()
            .waitForPendingWrites()
            .await()

    @Test
    fun anAddIsACountedCreateWithItsYearsAndTheOpenListShowsIt() =
        withOpen { listId, shown ->
            val ann = checkNotNull(on.auth.currentUser).uid
            val id = (items.add(listId, ItemFields(" Dune ", releaseYear = 1984)) as ItemAdd.Added).id
            shown.until { (it as? OpenList.Open)?.items?.any { item -> item.id == id } == true }
            synced()
            val item = on.read("lists/$listId/items/$id")
            assertEquals(
                listOf("Dune", false, 1984L, ann, ann, false),
                listOf("name", "have", "releaseYear", "createdBy", "updatedBy").map { item[it] } +
                    item.contains("reReleaseYear"),
            )
            val list = on.read("lists/$listId")
            assertEquals(listOf(1L, 0L, id), listOf(list["itemCount"], list["haveCount"], list["countedItem"]))
        }

    @Test
    fun anInvalidAddOrOneToAListNotInTheCopyWritesNothing() =
        withOpen(ListKind.PLAIN) { listId, shown ->
            shown.until { it is OpenList.Open }
            assertEquals(ItemAdd.Invalid(ItemInputError.Name(NameError.Empty)), items.add(listId, ItemFields(" ")))
            assertEquals(
                ItemAdd.Invalid(ItemInputError.Years(YearsError.NotOnPlainList)),
                items.add(listId, ItemFields("Milk", releaseYear = 2000)),
            )
            assertEquals(ItemAdd.Failed, items.add("noSuchList0000000000", ItemFields("Milk")))
            synced()
            assertEquals(0L, on.read("lists/$listId")["itemCount"])
        }

    @Test
    fun aSaveUpdatesOnlyTheChangedFieldsAndSendsTheFlipAsACountedBatchOfItsOwn() =
        withOpen { listId, shown ->
            val id = (items.add(listId, ItemFields("Dune", releaseYear = 1984)) as ItemAdd.Added).id
            shown.until { (it as? OpenList.Open)?.items?.size == 1 }
            synced()
            val listUpdated = on.read("lists/$listId").getTimestamp("updatedAt")

            assertEquals(ItemSave.Saved, items.save(listId, id, ItemFields("Dune Part One", reReleaseYear = 2021)))
            synced()
            val edited = on.read("lists/$listId/items/$id")
            // The cleared year is removed; a name or year edit does not write the list (M2.md L2).
            val fields = listOf("name", "have", "reReleaseYear").map { edited[it] }
            assertEquals(listOf("Dune Part One", false, 2021L), fields)
            assertFalse(edited.contains("releaseYear"))
            assertEquals(listUpdated, on.read("lists/$listId").getTimestamp("updatedAt"))

            // A rename and a tick in one Save: the rules deny a flip with a name change, so both landing shows the
            // split into an edit and a counted flip.
            assertEquals(ItemSave.Saved, items.save(listId, id, ItemFields("Dune", true, reReleaseYear = 2021)))
            synced()
            val item = on.read("lists/$listId/items/$id")
            assertEquals(listOf("Dune", true), listOf(item["name"], item["have"]))
            val list = on.read("lists/$listId")
            assertEquals(listOf(1L, id), listOf(list["haveCount"], list["countedItem"]))
            assertEquals(ItemSave.Removed, items.save(listId, "noSuchItem0000000000", ItemFields("X")))
        }

    @Test
    fun anOfflineEditOfAnItemAnotherPhoneDeletedFailsAsItemRemovedAndDoesNotBringItBack() =
        withOpen { listId, shown ->
            val id = (items.add(listId, ItemFields("Dune")) as ItemAdd.Added).id
            shown.until { (it as? OpenList.Open)?.items?.size == 1 }
            synced()
            val notice = async { withTimeout(WAIT_MS) { items.notices().first() } }
            val db = on.session.firestore()
            db.disableNetwork().await()
            assertEquals(ItemSave.Saved, items.save(listId, id, ItemFields("Dune Part One")))
            // Another phone's counted delete (M2.md L2), sent while this one is offline.
            val minusOne =
                JSONObject().put("fieldPath", "itemCount").put("increment", JSONObject().put("integerValue", "-1"))
            val count = JSONObject().put("document", FirebaseEmulator.document("lists/$listId"))
            FirebaseEmulator.commitAsAdmin(
                JSONObject().put("delete", FirebaseEmulator.document("lists/$listId/items/$id")),
                JSONObject().put("transform", count.put("fieldTransforms", JSONArray().put(minusOne))),
            )
            db.enableNetwork().await()
            assertEquals(ItemNotice(listId, id, DeniedWrite.ItemRemoved), notice.await())
            shown.until { (it as? OpenList.Open)?.items?.isEmpty() == true }
            assertFalse(on.read("lists/$listId/items/$id").exists())
            assertEquals(0L, on.read("lists/$listId")["itemCount"])
            assertEquals(ItemSave.Removed, items.save(listId, id, ItemFields("Dune again")))
        }

    @Test
    fun aListThatIsGoneOrNotReadableIsAccessLost() =
        withOpen { listId, shown ->
            shown.until { it is OpenList.Open }
            FirebaseEmulator.commitAsAdmin(JSONObject().put("delete", FirebaseEmulator.document("lists/$listId")))
            shown.until { it == OpenList.AccessLost }

            val annsList = (lists.create(ListKind.PLAIN, "Ann's") as ListCreation.Created).id
            synced()
            on.signIn("Bob")
            for (id in listOf(annsList, "noSuchList0000000000")) {
                val read = withTimeout(WAIT_MS) { items.open(id).first { it != OpenList.Loading } }
                assertEquals(OpenList.AccessLost, read)
            }
        }

    @Test
    fun anAddOfflineShowsAtOnceIsAnUnsentChangeWhileTheListIsOpenAndIsSentOnReconnect() =
        withOpen { listId, shown ->
            shown.until { it is OpenList.Open }
            val db = on.session.firestore()
            db.disableNetwork().await()
            val id = (items.add(listId, ItemFields("Offline")) as ItemAdd.Added).id
            shown.until { (it as? OpenList.Open)?.items?.any { item -> item.id == id } == true }
            assertTrue(on.session.unsentChangesSeen())
            db.enableNetwork().await()
            synced()
            withTimeout(WAIT_MS) { while (on.session.unsentChangesSeen()) delay(POLL_MS) }
            assertEquals("Offline", on.read("lists/$listId/items/$id")["name"])
        }

    private companion object {
        const val YEAR = 2026
        const val WAIT_MS = 10_000L
        const val POLL_MS = 50L
    }
}
