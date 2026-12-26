package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemDelete
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.ItemUndo
import dk.bjarkebjarke.tally.domain.list.ItemWrite
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSchema
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.ServerView
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CompletableDeferred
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Year
import java.time.ZoneOffset
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicInteger

// trace: M2-79.1
// trace: M2-79 SYNC-02.6
// trace: M2-177 LIST-01.8
// trace: M2-192 LIST-01.8
// trace: M2-322

private typealias OnMilk = suspend FirestoreItems.(listId: String, milk: ListItem) -> Unit

/**
 * M2-79 (docs/TESTING.md section 10, V4) on the emulators: Ann queues writes offline on her list shared with her
 * household, rules made stricter are deployed meanwhile ([FirebaseEmulator.loadShortItemNameRules]: item names of at
 * most 20 code points) and she comes back online. A write they deny is classified Rejected by M2-06's DeniedWrite,
 * resent once, denied again and dropped, and told of once on Items.denials, which the open list shows (SYNC-02); her
 * copy then equals the server. #1137: when a newer app raised the list's schemaVersion meanwhile, the denied write is
 * neither resent nor given back, but told of at once. #1326, #1327: nor is what a denied add held, when the newer app
 * wrote after the add was read back but before the give-back. The project's rules are put back in a finally block: the
 * suite shares the emulator (F4).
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
            EmulatorRest.commitAsAdmin(update("lists/$listId", "deleting" to bool(true)))
            online { classified(DeniedWrite.AccessLost) }
            assertEquals(listOf(ItemDenial(listId, milk.id, DeniedWrite.AccessLost)), told.value) // SYNC-02.4
        }

    // #1137, LIST-01.8: the rename is denied once a newer app raised the list's version: not resent, told of at once.
    @Test
    fun aRenameDeniedOnAListANewerAppWroteIsNotResentButToldOf() =
        onSharedList { listId, milk ->
            assertEquals(ItemSave.Saved, items.save(listId, milk, ItemFields(LONG_NAME), false))
            EmulatorRest.commitAsAdmin(update("lists/$listId", "schemaVersion" to int(NEWER)))
            online { classified(DeniedWrite.Rejected) } // one answer: a resend would be denied too
            assertEquals(listOf(ItemDenial(listId, milk.id, DeniedWrite.Rejected)), told.value)
            shownReadOnly()
            assertCopyEqualsServer(listId)
        }

    // #1137: another phone ticked Milk, so Ann's delete miscounts it (Stale on a known version, whose resend lands).
    @Test
    fun aDeleteDeniedByACountRaceOnAListANewerAppWroteIsNotResentButToldOf() =
        onSharedList { listId, milk ->
            assertEquals(ItemDelete.Deleted::class, items.delete(listId, milk.id)::class)
            EmulatorRest.commitAsAdmin(
                update("lists/$listId/items/${milk.id}", "have" to bool(true)),
                update("lists/$listId", "haveCount" to int(1), "schemaVersion" to int(NEWER)),
            )
            online { classified(DeniedWrite.Rejected) }
            assertEquals(listOf(ItemDenial(listId, milk.id, DeniedWrite.Rejected)), told.value)
            assertEquals("Milk", on.read("lists/$listId/items/${milk.id}").getString("name"))
            shownReadOnly()
            assertCopyEqualsServer(listId)
            on.assertCountsEqualARecount(listId, 1, 1)
        }

    // #1137: what a denied add held, found on the server with a newer version, is not given back; the rename is told
    // of, the tick is not, as the server holds it already.
    @Test
    fun aRenameHeldByAnAddFoundOnAListANewerAppWroteIsNotGivenBackButToldOf() =
        onSharedList { listId, milk ->
            val writes = changesHeldByAFoundAdd(listId, milk, NEWER) { classified(DeniedWrite.Benign) }
            assertEquals(listOf(ItemWrite.Create, ItemWrite.Update, ItemWrite.Update), writes)
        }

    // #1137: the same, but the rename and the tick are answered after the add was found: each is read back itself.
    @Test
    fun aRenameAnsweredAfterItsAddWasFoundOnAListANewerAppWroteIsNotResentButToldOf() =
        onSharedList { listId, milk ->
            val answers = TaskCompletionSource<Unit>()
            val writes =
                changesHeldByAFoundAdd(listId, milk, NEWER, answers) {
                    assertEquals(DeniedWrite.Benign, withTimeout(WAIT_MS) { kinds.receive() }) // the add, found
                    answers.setResult(Unit)
                    classified(DeniedWrite.Rejected, DeniedWrite.Benign)
                }
            assertEquals(listOf(ItemWrite.Create, ItemWrite.Update, ItemWrite.Update), writes)
        }

    // The negative of the two above: on the known version the held rename is given back, denied again and told of.
    @Test
    fun aRenameHeldByAnAddFoundOnAListOfTheKnownVersionIsGivenBack() =
        onSharedList { listId, milk ->
            val writes =
                changesHeldByAFoundAdd(listId, milk, ListSchema.KNOWN_VERSION) {
                    classified(DeniedWrite.Benign, DeniedWrite.Rejected)
                }
            assertEquals(listOf(ItemWrite.Create) + List(3) { ItemWrite.Update }, writes)
        }

    // #1327: the add is found on the known version, a newer app writes the list, and only then are the rename and the
    // tick answered: the give-back sends nothing, and the rename is told of.
    @Test
    fun aRenameAnsweredOnceANewerAppWroteTheListItsAddWasFoundOnIsNotGivenBackButToldOf() =
        onSharedList { listId, milk ->
            val answers = TaskCompletionSource<Unit>()
            val writes =
                changesHeldByAFoundAdd(listId, milk, ListSchema.KNOWN_VERSION, answers) {
                    assertEquals(DeniedWrite.Benign, withTimeout(WAIT_MS) { kinds.receive() }) // the add, found
                    raiseVersion(listId)
                    answers.setResult(Unit)
                    classified()
                }
            assertEquals(listOf(ItemWrite.Create, ItemWrite.Update, ItemWrite.Update), writes)
        }

    // #1326: the add is resent to a list of the known version, a newer app writes the list, and only then does the
    // phone's code hear that the add landed: neither the held rename nor the held tick is sent, and each is told of.
    @Test
    fun aRenameAndATickHeldByAnAddThatLandedBeforeANewerAppWroteAreNotGivenBackButToldOf() =
        onSharedList { listId, milk ->
            val add = ResentAdd(listId, milk)
            add.lands { raiseVersion(listId) }
            add.assertDropped()
        }

    // The negative of the one above: on the known version both are given back, and nothing is told of.
    @Test
    fun aRenameAndATickHeldByAnAddThatLandedOnAListOfTheKnownVersionAreGivenBack() =
        onSharedList { listId, milk ->
            val add = ResentAdd(listId, milk)
            add.lands()
            add.assertGivenBack(RENAMED, updates = 2)
        }

    // As #1326, but the newer app ticked the item too: the server holds the tick, so the rename alone is told of.
    @Test
    fun aTickHeldByAnAddIsNotToldOfWhenTheNewerAppTickedTheItemItself() =
        onSharedList { listId, milk ->
            val add = ResentAdd(listId, milk)
            add.lands { ticked(listId, add.opened.id, NEWER) }
            classified()
            add.assertNotSent(listOf(ItemDenial(listId, add.opened.id, DeniedWrite.Rejected)), have = true)
        }

    // Ann's tick and untick changed nothing: the untick does not undo the tick another phone made since.
    @Test
    fun anUntickThatChangedNothingDoesNotUndoATickMadeOnAnotherPhoneSince() =
        onSharedList { listId, milk ->
            val add = ResentAdd(listId, milk)
            add.lands(
                held = { eggs ->
                    add.tickAndUntick()
                    assertEquals(ItemSave.Saved, add.phone.save(listId, eggs, ItemFields(RENAMED), false))
                },
            ) { ticked(listId, add.opened.id, ListSchema.KNOWN_VERSION) }
            add.assertGivenBack(RENAMED, updates = 1)
        }

    // The check finds the item gone, deleted on another phone: what was held is not dropped unseen (SYNC-02.3).
    @Test
    fun aRenameAndATickHeldByAnAddWhoseItemWasDeletedSinceTellOfTheRemovedItem() =
        onSharedList { listId, milk ->
            val add = ResentAdd(listId, milk)
            add.lands {
                EmulatorRest.commitAsAdmin(
                    JSONObject().put("delete", EmulatorRest.document("lists/$listId/items/${add.opened.id}")),
                    update("lists/$listId", "itemCount" to int(1)),
                )
            }
            classified(DeniedWrite.Superseded, DeniedWrite.ItemRemoved) // the rename, by the tick made after it
            assertEquals(listOf(ItemDenial(listId, add.opened.id, DeniedWrite.ItemRemoved)), told.value)
        }

    // A tick unticked again leaves nothing to give back, so the list is not read for it.
    @Test
    fun theListIsNotCheckedWhenTheGiveBackWouldSendNothing() =
        onSharedList { listId, milk ->
            val add = ResentAdd(listId, milk)
            add.lands(held = { add.tickAndUntick() })
            classified()
            assertFalse(add.checking.isCompleted)
            add.assertNotSent(emptyList())
        }

    // A rename made while the list is checked is newer than the held one, which must not land over it.
    @Test
    fun aRenameMadeWhileTheListIsCheckedWinsOverTheHeldOne() =
        onSharedList { listId, milk ->
            val checked = TaskCompletionSource<Unit>()
            val add = ResentAdd(listId, milk) { real -> checked.task.continueWithTask { real() } }
            add.lands()
            withTimeout(WAIT_MS) { add.checking.await() }
            assertEquals(ItemSave.Saved, add.phone.save(listId, add.opened, ItemFields("Free eggs"), false))
            checked.setResult(Unit)
            add.assertGivenBack("Free eggs", updates = 2) // the newer rename and the held tick
        }

    // Nobody is signed in any more when the check is answered: nothing is sent, nor told of.
    @Test
    fun aRenameAndATickAreNotGivenBackAfterASignOutWhileTheListIsChecked() =
        onSharedList { listId, milk ->
            val checked = TaskCompletionSource<Unit>()
            val add = ResentAdd(listId, milk) { checked.task.continueWith { ServerView.Readable(2, false) } }
            add.lands()
            withTimeout(WAIT_MS) { add.checking.await() }
            on.auth.signOut()
            checked.setResult(Unit)
            assertNull(withTimeoutOrNull(QUIET_MS) { kinds.receive() })
            on.signIn("Ann")
            add.assertNotSent(emptyList())
        }

    // With no connection for the check, the phone's copy of the list decides, as for any change made offline.
    @Test
    fun aCheckThatFailsLeavesTheGiveBackToTheCopyOfTheList() =
        onSharedList { listId, milk ->
            val newer = ResentAdd(listId, milk) { unavailable() }
            newer.lands {
                raiseVersion(listId)
                shownReadOnly()
            }
            newer.assertDropped()
        }

    @Test
    fun aCheckThatFailsOnACopyOfTheKnownVersionGivesBack() =
        onSharedList { listId, milk ->
            val add = ResentAdd(listId, milk) { unavailable() }
            add.lands()
            add.assertGivenBack(RENAMED, updates = 2)
        }

    // A connection that is up but silent never answers the check: it is given up, and the copy decides as above.
    @Test
    fun aCheckThatIsNeverAnsweredOnACopyOfTheKnownVersionGivesBack() =
        onSharedList { listId, milk ->
            val add = ResentAdd(listId, milk, CommitSeams().checkSeconds) { TaskCompletionSource<ServerView>().task }
            add.lands()
            add.assertGivenBack(RENAMED, updates = 2)
        }

    // M2-322, finding 1 of the second code review (#1207): Ann deletes Milk offline while Bob ticks it. Her delete is
    // refused and the connection drops before the server is read: read again once it is back, the delete lands.
    @Test
    fun aRefusedDeleteWhoseReadBackLosesTheConnectionIsSentAgainOnceItIsBack() =
        cutWhileChecked(DeniedWrite.Stale, bob = true, end = null) { list, milk -> delete(list, milk.id) }

    // The same, but Ann taps Undo while the delete waits for the connection and Milk is back on her list (ITEM-03.1).
    @Test
    fun aRefusedDeleteUndoneWhileItsReadBackWaitsForTheConnectionIsNotSentAgain() {
        val undo: OnMilk = { list, milk -> assertEquals(ItemUndo.Queued, undo(list, milk)) }
        cutWhileChecked(DeniedWrite.Superseded, bob = true, end = true, undo) { list, milk -> delete(list, milk.id) }
    }

    // Bob made the same delete or tick, and takes it back while Ann's waits: hers is told of, not sent over his.
    @Test
    fun aRefusedDeleteTheServerHeldIsNotSentOverAnUndoMadeWhileItWaited() =
        cutWhileChecked(DeniedWrite.Rejected, bob = null, end = false, takenBack) { list, milk ->
            delete(list, milk.id)
        }

    @Test
    fun aRefusedTickTheServerHeldIsNotSentOverAnUntickMadeWhileItWaited() =
        cutWhileChecked(DeniedWrite.Rejected, bob = true, end = false, takenBack) { list, milk ->
            setHave(list, milk.id, true)
        }

    private val takenBack: OnMilk = { list, milk -> milkIs(list, milk.id, false) }

    /** Bob leaves Milk, the only item, ticked or not ([have]), or gone (null). */
    private fun milkIs(
        listId: String,
        id: String,
        have: Boolean?,
    ) {
        val path = "lists/$listId/items/$id"
        val gone = JSONObject().put("delete", EmulatorRest.document(path))
        val item = have?.let { update(path, "name" to str("Milk"), "have" to bool(it)) } ?: gone
        val counts = listOf(have != null, have == true).map { int(if (it) 1 else 0) }
        EmulatorRest.commitAsAdmin(item, update("lists/$listId", "itemCount" to counts[0], "haveCount" to counts[1]))
    }

    /**
     * Ann's [change], made offline, is refused as [bob] left Milk otherwise ([milkIs]), and the connection drops before
     * the server is read; [meanwhile] runs before it is back. The change is read once more then: [expected], told of
     * when Rejected, with Milk as [end] at last.
     */
    private fun cutWhileChecked(
        expected: DeniedWrite,
        bob: Boolean?,
        end: Boolean?,
        meanwhile: OnMilk = { _, _ -> },
        change: OnMilk,
    ) = onSharedList { listId, milk ->
        val asked = CompletableDeferred<Unit>()
        val first = TaskCompletionSource<ServerView>()
        val again = AtomicInteger()
        val readBack = { store: FirebaseFirestore, list: String, item: String ->
            val real = { on.session.serverView(store, list, item).also { again.incrementAndGet() } }
            if (asked.complete(Unit)) first.task else real()
        }
        val former = FirestoreFormerMembers(on.session, on.auth)
        val phone = FirestoreItems(on.session, on.auth, { YEAR }, former, CommitSeams(readBack)) { kinds.trySend(it) }
        phone.change(listId, milk)
        milkIs(listId, milk.id, bob)
        db.enableNetwork().await()
        withTimeout(WAIT_MS) { asked.await() } // the change was denied and its read-back asked for
        db.disableNetwork().await()
        first.setException(FirebaseFirestoreException("offline", FirebaseFirestoreException.Code.UNAVAILABLE))
        assertNull(withTimeoutOrNull(QUIET_MS) { kinds.receive() })
        assertEquals(0, again.get()) // a transaction reaches the emulator here: the read waits for the connection
        phone.meanwhile(listId, milk)
        db.enableNetwork().await()
        classified(expected)
        on.assertCountsEqualARecount(listId, if (end == null) 0 else 1, if (end == true) 1 else 0)
        assertEquals(1, again.get())
        val lost = listOf(ItemDenial(listId, milk.id, expected)).filter { expected == DeniedWrite.Rejected }
        assertEquals(lost, told.value)
    }

    // A list being deleted is no read-only list: the lost list is told of (SYNC-02.4), not a dropped change.
    @Test
    fun aRenameAndATickHeldByAnAddOnAListBeingDeletedSinceTellOfTheLostList() =
        onSharedList { listId, milk ->
            val add = ResentAdd(listId, milk)
            add.lands { EmulatorRest.commitAsAdmin(update("lists/$listId", "deleting" to bool(true))) }
            classified(DeniedWrite.AccessLost, DeniedWrite.AccessLost)
            assertEquals(List(2) { ItemDenial(listId, add.opened.id, DeniedWrite.AccessLost) }, told.value)
        }

    private fun unavailable(): Task<ServerView> =
        Tasks.forException(FirebaseFirestoreException("offline", FirebaseFirestoreException.Code.UNAVAILABLE))

    /** Another phone, whose app writes [version], ticks the item [id], the only one ticked on the list [listId]. */
    private fun ticked(
        listId: String,
        id: String,
        version: Int,
    ) = EmulatorRest.commitAsAdmin(
        update("lists/$listId/items/$id", "have" to bool(true)),
        update("lists/$listId", "haveCount" to int(1), "schemaVersion" to int(version)),
    )

    /** A newer app writes the list [listId]. */
    private fun raiseVersion(listId: String) =
        EmulatorRest.commitAsAdmin(update("lists/$listId", "schemaVersion" to int(NEWER)))

    /**
     * Ann's add of Eggs, and her rename to [RENAMED] and tick of it, on a [phone] offline. Once it [lands], rules that
     * deny every write refused all three, the add was read back under the project's rules and its resend landed. The
     * read of the list before the give-back is listRead's, given the real one, and completes [checking] once asked for.
     */
    private inner class ResentAdd(
        private val listId: String,
        milk: ListItem,
        checkSeconds: Long = LONG_CHECK_S,
        listRead: (real: () -> Task<ServerView>) -> Task<ServerView> = { it() },
    ) {
        val checking = CompletableDeferred<Unit>()
        private val readBack = TaskCompletionSource<Unit>()
        private val answer = TaskCompletionSource<Unit>()
        private val queued = LinkedBlockingQueue<ItemWrite>()
        private val seams =
            CommitSeams(
                readBack = { store, list, item ->
                    val real = { on.session.serverView(store, list, item) }
                    if (readBack.task.isComplete) {
                        checking.complete(Unit)
                        listRead(real)
                    } else {
                        readBack.task.continueWithTask { real() }
                    }
                },
                gate = { batch ->
                    queued.put(batch.write)
                    answer.task.takeIf {
                        queued.count { write -> write == ItemWrite.Create } == 2 && batch.write == ItemWrite.Create
                    }
                },
                checkSeconds,
            )
        val phone =
            FirestoreItems(
                on.session,
                on.auth,
                { Year.now(ZoneOffset.UTC).value },
                FirestoreFormerMembers(on.session, on.auth),
                seams,
            ) { kinds.trySend(it) }
        var opened = milk // Eggs, once added
            private set

        /** The add, then [held]; the add's resend landed, its answer reaches the phone's code once [meanwhile] ran. */
        suspend fun lands(
            held: suspend (eggs: ListItem) -> Unit = {
                assertEquals(ItemSave.Saved, phone.save(listId, it, ItemFields(RENAMED), true))
            },
            meanwhile: suspend () -> Unit = {},
        ) {
            val eggs = (phone.add(listId, ItemFields("Eggs")) as ItemAdd.Added).id
            opened = opened.copy(id = eggs, name = "Eggs")
            held(opened)
            FirebaseEmulator.loadWritesDeniedRules()
            try {
                db.enableNetwork().await()
                db.waitForPendingWrites().await()
            } finally {
                FirebaseEmulator.restoreProjectRules()
            }
            readBack.setResult(Unit)
            assertEquals(DeniedWrite.Rejected, withTimeout(WAIT_MS) { kinds.receive() }) // the add; the rest is held
            db.waitForPendingWrites().await()
            meanwhile()
            answer.setResult(Unit)
        }

        suspend fun tickAndUntick() =
            listOf(true, false).forEach { assertEquals(ItemTick.Queued, phone.setHave(listId, opened.id, it)) }

        /** The held rename and tick were not sent, and each was told of. */
        suspend fun assertDropped() {
            classified()
            assertNotSent(List(2) { ItemDenial(listId, opened.id, DeniedWrite.Rejected) })
        }

        suspend fun assertNotSent(
            denials: List<ItemDenial>,
            have: Boolean = false,
        ) {
            assertEquals(denials, told.value)
            assertEquals(
                listOf(ItemWrite.Create, ItemWrite.Update, ItemWrite.Update, ItemWrite.Create),
                queued.toList(),
            )
            assertServer("Eggs", have)
        }

        /** After the add's resend [updates] ticks and edits were queued: the item is [name], ticked, nothing told. */
        suspend fun assertGivenBack(
            name: String,
            updates: Int,
        ) {
            withTimeout(WAIT_MS) { open.first { it.shown().any { item -> item.name == name && item.have } } }
            classified()
            assertEquals(emptyList<ItemDenial>(), told.value)
            assertEquals(List(updates) { ItemWrite.Update }, queued.toList().takeLastWhile { it != ItemWrite.Create })
            assertServer(name, have = true)
        }

        private suspend fun assertServer(
            name: String,
            have: Boolean,
        ) {
            val item = on.read("lists/$listId/items/${opened.id}")
            assertEquals(listOf<Any?>(name, have), listOf(item.getString("name"), item.getBoolean("have")))
            on.assertCountsEqualARecount(listId, 2, if (have) 1 else 0)
        }
    }

    /**
     * Ann's add of Eggs, on the server already and ticked there (as when its answer was lost and the SDK sends it
     * again) on the list now at [version], and her rename and tick of it are denied; the add's read-back waits till
     * the server answered both, whose answers reach the phone's code once [answers], if any, is done. Once
     * [classified] ran and the rename alone was told of, once: what Ann's phone queued, in order.
     */
    private suspend fun changesHeldByAFoundAdd(
        listId: String,
        milk: ListItem,
        version: Int,
        answers: TaskCompletionSource<Unit>? = null,
        classified: suspend () -> Unit,
    ): List<ItemWrite> {
        val queued = LinkedBlockingQueue<ItemWrite>()
        val seams =
            CommitSeams(
                readBack = { store, list, item ->
                    store.waitForPendingWrites().continueWithTask { on.session.serverView(store, list, item) }
                },
                gate = { batch ->
                    queued.put(batch.write)
                    answers?.task.takeIf { batch.write == ItemWrite.Update }
                },
                LONG_CHECK_S,
            )
        val former = FirestoreFormerMembers(on.session, on.auth)
        val phone =
            FirestoreItems(on.session, on.auth, { Year.now(ZoneOffset.UTC).value }, former, seams) {
                kinds.trySend(it)
            }
        val eggs = (phone.add(listId, ItemFields("Eggs")) as ItemAdd.Added).id
        val opened = milk.copy(id = eggs, name = "Eggs")
        assertEquals(ItemSave.Saved, phone.save(listId, opened, ItemFields(LONG_NAME), true))
        EmulatorRest.commitAsAdmin(
            update("lists/$listId/items/$eggs", "name" to str("Eggs"), "have" to bool(true)),
            update(
                "lists/$listId",
                "itemCount" to int(2),
                "haveCount" to int(1),
                "schemaVersion" to int(version),
            ),
        )
        online(classified)
        assertEquals(listOf(ItemDenial(listId, eggs, DeniedWrite.Rejected)), told.value)
        assertEquals("Eggs", on.read("lists/$listId/items/$eggs").getString("name"))
        on.assertCountsEqualARecount(listId, 2, 1)
        return queued.toList()
    }

    /** The open list shows the version a newer app wrote: the phone's copy of the list doc has it. */
    private suspend fun shownReadOnly() =
        withTimeout(WAIT_MS) { open.first { (it as? OpenList.Open)?.list?.editable == false } }

    /** A REST boolean value. */
    private fun bool(value: Boolean) = JSONObject().put("booleanValue", value)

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
        const val LONG_CHECK_S = 60L // a slow test device does not end the check early
        const val YEAR = 2001
        const val NEWER = ListSchema.KNOWN_VERSION + 1 // a schemaVersion only a newer app writes
        const val RENAMED = "Brown eggs"
        val LONG_NAME = "M".repeat(FirebaseEmulator.SHORT_ITEM_NAME + 1) // a name only the stricter rules deny
    }
}
