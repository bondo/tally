package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import dk.bjarkebjarke.tally.domain.list.ListRename
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-128.4.2.2.3 LIST-03.1 LIST-04.1
// trace: M2-128.4.2.2

/**
 * M2-128.4.2.2.3 on the emulators, with the steps of [NewListOpenEmulatorTest]: Ann renames or deletes a new list the
 * server refused, while the phone's copy has none and only what is kept of it says that there is one.
 */
@RunWith(AndroidJUnit4::class)
class NewListRenameDeleteEmulatorTest {
    private val open = NewListOpenEmulatorTest()
    private val screen = OpenListAccessEmulatorTest()
    private val new get() = open.new
    private val db get() = new.on.session.firestore()
    private val kept get() = new.on.session.keptLists.kept.value

    /** The app's lists, whose creates are the refused ones. */
    private val lists by lazy { new.listsOver(new.refusing) }

    @Before
    fun setUp() = open.setUp()

    @After
    fun tearDown() = open.tearDown()

    @Test // the list is sent again under its last name
    fun aRenameWhileTheListIsRefusedIsItsNameOnTheServer() =
        open.openWhileRefused { id, shown, answer ->
            assertEquals(null, new.on.session.cachedList(id))
            assertEquals(ListRename.Renamed, lists.rename(id, "Series"))
            assertEquals(ListRename.Renamed, lists.rename(id, "Movies"))
            answer.setResult(Unit)
            assertThereAs("Movies", id)
            with(screen) { shown.until("the new name") { (it as? OpenList.Open)?.list?.name == "Movies" } }
        }

    @Test // offline, so the rename is queued behind the list
    fun aRenameWhileTheListIsSentAgainIsItsNameOnTheServer() =
        open.openWhileRefused { id, _, answer ->
            db.disableNetwork().await()
            answer.setResult(Unit)
            until { new.on.session.cachedList(id) != null }
            assertEquals(ListRename.Renamed, lists.rename(id, "Movies"))
            db.enableNetwork().await()
            assertThereAs("Movies", id)
        }

    // trace: M2-128.4.2.2.3 SYNC-02.6
    @Test // one message, "2 changes could not be saved": the list and Milk, not the rename
    fun aRenameOfAListRefusedForGoodIsNotToldOfApart() =
        open.openWhileRefused(listens = true) { id, shown, answer ->
            val milk = checkNotNull(kept[id]).items.single().id
            assertEquals(ListRename.Renamed, lists.rename(id, "Movies"))
            FirebaseEmulator.loadWritesDeniedRules()
            try {
                answer.setResult(Unit)
                new.settled()
            } finally {
                FirebaseEmulator.restoreProjectRules()
            }
            with(screen) { shown.until("never saved") { it == OpenList.NeverSaved } }
            assertEquals(listOf(null, milk).map { ItemDenial(id, it, DeniedWrite.Rejected) }, new.told)
        }

    @Test
    fun aRenameOfARefusedListSomeoneElseDeletedSinceFails() =
        open.openWhileRefused { id, shown, answer ->
            val milk = checkNotNull(kept[id]).items.single().id
            answer.setResult(Unit)
            assertThereAs("Films", id)
            val gone = listOf("lists/$id/items/$milk", "lists/$id")
            val deletes = gone.map { JSONObject().put("delete", EmulatorRest.document(it)) }
            EmulatorRest.commitAsAdmin(*deletes.toTypedArray())
            with(screen) { shown.until("access lost") { it == OpenList.AccessLost } }
            // a denied listen leaves the list in the phone's copy: the overview, read anew, takes it out
            withTimeout(WAIT_MS) { lists.overview().first { it?.lists?.isEmpty() == true } }
            assertEquals(null, new.on.session.cachedList(id))
            assertEquals(ListRename.Failed, lists.rename(id, "Movies"))
            new.settled()
            assertEquals(false, EmulatorAdminReads.exists("lists/$id"))
            assertEquals(emptyList<ItemDenial>(), new.told)
        }

    @Test // it is kept still, as no screen shows it, but the copy has it as being deleted
    fun aRefusedListAnotherPhoneIsDeletingSinceIsNeitherRenamedNorDeletedHere() =
        refusedClosed { id, _, answer ->
            answer.setResult(Unit)
            assertThereAs("Films", id)
            EmulatorRest.commitAsAdmin(update("lists/$id", "deleting" to JSONObject().put("booleanValue", true)))
            new.on.session
                .list(id)
                .get(Source.SERVER)
                .await()
            assertEquals(setOf(id), kept.keys)
            assertEquals(ListRename.Failed, lists.rename(id, "Movies"))
            assertEquals(ListDeletion.Failed, lists.delete(id))
        }

    @Test
    fun aRenameOfAListFoundOnTheServerThatThePhoneHasNotReadYetIsItsNameThere() =
        found { id, _, check ->
            assertEquals(ListRename.Renamed, lists.rename(id, "Movies"))
            check.setResult(Unit)
            assertThereAs("Movies", id)
        }

    // Its item is not brought back, and all that is told of is a lost list, which the app leaves out of one deleted
    // here (LostElsewhere.deletedHere).
    @Test
    fun aListFoundOnTheServerThatThePhoneHasNotReadYetIsDeletedThere() =
        found { id, milk, check ->
            assertEquals(ListDeletion.Deleted, lists.delete(id))
            assertEquals(emptySet<String>(), kept.keys)
            check.setResult(Unit)
            new.settled()
            assertEquals(false, EmulatorAdminReads.exists("lists/$id"))
            assertEquals(false, EmulatorAdminReads.exists("lists/$id/items/$milk"))
            assertEquals(emptyList<ItemDenial>(), new.told.filterNot { it.kind == DeniedWrite.AccessLost })
        }

    /**
     * [block] with a refused list and its item's id: its read-back found it on the server, as an earlier send whose
     * answer was lost had landed. The phone's copy has no list, as no listener is there to bring it, and the item
     * waits for the check that [block] is given.
     */
    private fun found(block: suspend (String, String, TaskCompletionSource<Unit>) -> Unit) =
        refusedClosed { id, milk, answer ->
            val uid = checkNotNull(new.on.auth.currentUser).uid
            val made = arrayOf("kind" to str("PLAIN"), "name" to str("Films"), "createdBy" to str(uid))
            val rest = arrayOf("schemaVersion" to int(1), "itemCount" to int(0), "haveCount" to int(0))
            EmulatorRest.commitAsAdmin(update("lists/$id", *made, *rest))
            val check = TaskCompletionSource<Unit>()
            new.checks = check.task
            answer.setResult(Unit)
            until { new.readBacks == 1 }
            assertEquals(null, new.on.session.deniedLists.creates.value[id])
            assertEquals(null, new.on.session.cachedList(id))
            block(id, milk, check)
        }

    /** [block] with a list refused with its item Milk, by their ids, once its screen was closed; and its read-back. */
    private fun refusedClosed(block: suspend (String, String, TaskCompletionSource<Unit>) -> Unit) =
        new.refusedTillReadBack { id, answer ->
            val milk =
                new.refused(id, listens = false) {
                    coroutineScope { with(screen) { opened(id, new.items) { it.untilItems("Milk") } } }
                }
            new.settled()
            block(id, milk, answer)
        }

    /** Every change was sent: the server has the list [id], named [name], with Milk, and nothing is told of. */
    private suspend fun assertThereAs(
        name: String,
        id: String,
    ) {
        new.settled()
        assertEquals(name, new.on.read("lists/$id").getString("name"))
        val items = db.collection("lists/$id/items").get(Source.SERVER).await()
        assertEquals(listOf("Milk"), items.map { it.getString("name") })
        new.on.assertCountsEqualARecount(id, 1, 0)
        assertEquals(emptyList<ItemDenial>(), new.told)
    }

    private suspend fun until(test: suspend () -> Boolean) = withTimeout(WAIT_MS) { while (!test()) delay(POLL_MS) }

    private companion object {
        const val WAIT_MS = 10_000L
        const val POLL_MS = 20L
    }
}
