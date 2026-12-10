package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.YearsError
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemInputError
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * M2-19 against the Auth and Firestore emulators (`ui` job) with the project's rules: [FirestoreItems]' open list and
 * counted add (PLAN 3.1 Items), access lost and unsent changes (M2.md L19), with the users of [HouseholdsEmulatorTest].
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
