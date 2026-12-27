package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.data.household.withLinkedPhone
import dk.bjarkebjarke.tally.data.shape.ListPayloads
import dk.bjarkebjarke.tally.data.shape.OrderPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.connectivity.ConnectionResult
import dk.bjarkebjarke.tally.domain.export.DataExport
import dk.bjarkebjarke.tally.domain.export.ExportFormat
import dk.bjarkebjarke.tally.domain.export.ExportOutcome
import dk.bjarkebjarke.tally.domain.export.ExportRead
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.OpenList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

// trace: M2-115

/**
 * [DataExport] over [FirestoreExportSource] against the Auth and Firestore emulators (`ui` job) with the project's
 * rules: items added out of order come out of the file in the app's order (ITEM-05), after the UTF-8 marker; which
 * lists the source reads, and that a read it cannot make whole, from the server, fails (M2-142).
 */
@RunWith(AndroidJUnit4::class)
class ExportEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val membership by lazy { FirestoreCurrentMembership(on.session, on.auth) }
    private val lists by lazy { FirestoreLists(on.session, on.auth, membership) }
    private val items by lazy { FirestoreItems(on.session, on.auth) { YEAR } }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() {
        FirebaseEmulator.restoreProjectRules()
        on.tearDown()
    }

    /** A new list of [kind] with [fields] added in the order given, each write on the server. */
    private suspend fun filled(
        kind: ListKind,
        name: String,
        vararg fields: ItemFields,
    ) {
        val listId = (lists.create(kind, name) as ListCreation.Created).id
        val shown = MutableStateFlow<OpenList>(OpenList.Loading)
        coroutineScope {
            val collector =
                launch(start = CoroutineStart.UNDISPATCHED) { items.open(listId).collect { shown.value = it } }
            shown.first { it is OpenList.Open }
            fields.forEach { check(items.add(listId, it) is ItemAdd.Added) { "not added: ${it.name}" } }
            shown.first { (it as? OpenList.Open)?.items?.size == fields.size }
            on.session
                .firestore()
                .waitForPendingWrites()
                .await()
            collector.cancel()
        }
    }

    /** A new list of the signed-in user holding one item, shared with their household when [share] is set: its id. */
    private suspend fun listNamed(
        name: String,
        share: Boolean = false,
    ): String {
        val db = on.session.firestore()
        val id = (lists.create(ListKind.PLAIN, name) as ListCreation.Created).id
        db.waitForPendingWrites().await() // an add and a share start from the list on the server
        on.read("lists/$id")
        check(items.add(id, ItemFields("$name item")) is ItemAdd.Added)
        db.waitForPendingWrites().await()
        if (share) assertEquals(ListSharing.Done, lists.share(id))
        return id
    }

    /** Each list of [read] with its items' names, by list name; a list read twice stays twice. */
    private fun named(read: ExportRead): List<Pair<String, List<String>>> =
        (read as ExportRead.Lists)
            .lists
            .map { exported -> exported.list.name to exported.items.map { it.name } }
            .sortedBy { it.first }

    private fun expected(vararg names: String) = names.map { it to listOf("$it item") }

    /**
     * Ann, signed in on a new instance (nothing in its copy), owns a private list, one shared with Home and one being
     * deleted; Bob, in Home, has one shared with it and a private one.
     */
    private suspend fun homeOfLists() {
        on.signIn("Ann")
        val home = on.member(on.households.create("Home"))
        val code = checkNotNull(on.households.inviteCode(home))
        on.signIn("Bob")
        on.households.join(code)
        listNamed("Bobs shared", share = true)
        listNamed("Bobs private")
        on.signIn("Ann")
        listNamed("Anns private")
        listNamed("Anns shared", share = true)
        val going = listNamed("Anns going")
        on.session
            .firestore()
            .document("lists/$going")
            .update(ListPayloads.deleting().toFirestore()) // a delete that ended after its flag
            .await()
        on.signIn("Ann")
    }

    // trace: M2-142
    @Test
    fun theSourceReadsOwnAndHouseholdListsOnceEachWithTheirItemsAndNoListBeingDeleted() =
        on.emulatorTest {
            homeOfLists()

            val read = FirestoreExportSource(on.session, membership).read()

            assertEquals(expected("Anns private", "Anns shared", "Bobs shared"), named(read))
        }

    // trace: M2-142
    @Test
    fun offlineTheReadFailsAlsoWhenTheCopyHoldsEveryList() =
        on.emulatorTest {
            homeOfLists()
            val source = FirestoreExportSource(on.session, membership)
            assertEquals(3, named(source.read()).size) // the copy now holds what was read
            on.session
                .firestore()
                .disableNetwork()
                .await()

            assertEquals(ExportRead.Failed, source.read())

            on.session
                .firestore()
                .enableNetwork()
                .await()
        }

    // trace: M2-142
    @Test
    fun aListWhoseItemsCannotBeReadFailsTheWholeRead() =
        on.emulatorTest {
            val ann = on.signIn("Ann")
            listNamed("Anns private")
            on.signIn("Ann") // nothing of the items in the copy
            FirebaseEmulator.loadSubcollectionsUnreadableRules()
            on.read("users/$ann") // what the source reads before the items is still readable
            on.session
                .firestore()
                .collection("lists")
                .whereEqualTo("createdBy", ann)
                .get(Source.SERVER)
                .await()

            assertEquals(ExportRead.Failed, FirestoreExportSource(on.session, membership).read())
        }

    @Test
    fun theCsvHoldsEachListsItemsInTheAppsOrder() =
        on.emulatorTest {
            on.signIn("Ann")
            filled(
                ListKind.PLAIN,
                "Food",
                ItemFields("Åse"),
                ItemFields("zebra"),
                ItemFields("Apple"),
                ItemFields("milk"),
            )
            filled(
                ListKind.COLLECTION,
                "Films",
                ItemFields("No year"),
                ItemFields("Alien", releaseYear = 1979),
                ItemFields("Zulu", releaseYear = 1964),
                ItemFields("Brazil", releaseYear = 1985),
            )

            val export = DataExport({ true }, FirestoreExportSource(on.session, membership)) { Instant.EPOCH }
            val done = export.prepare(ExportFormat.Csv) as ConnectionResult.Done
            val content = (done.value as ExportOutcome.Ready).file.content

            assertEquals("\uFEFFlist,type,item,have,releaseYear,reReleaseYear", content.substringBefore("\r\n"))
            val rows = content.trimEnd().split("\r\n").drop(1)
            // The order of the lists is not the subject; the order of the rows within each is.
            assertEquals(
                listOf("Apple", "milk", "zebra", "Åse").map { "Food,plain,$it,false,," },
                rows.filter { it.startsWith("Food,") },
            )
            assertEquals(
                listOf("Zulu,false,1964,", "Alien,false,1979,", "Brazil,false,1985,", "No year,false,,")
                    .map { "Films,collection,$it" },
                rows.filter { it.startsWith("Films,") },
            )
        }

    /** A new plain list [name] with an item of each of [names], on the server: its id and the items', in that order. */
    private suspend fun plainList(
        name: String,
        vararg names: String,
    ): Pair<String, List<String>> {
        val db = on.session.firestore()
        val id = (lists.create(ListKind.PLAIN, name) as ListCreation.Created).id
        val added = names.map { (items.add(id, ItemFields(it)) as ItemAdd.Added).id }
        db.waitForPendingWrites().await()
        return id to added
    }

    // trace: M2-270.7.1 ITEM-08.13
    @Test
    fun aListInMyOrderIsWrittenInItAndAFailedReadOfTheOrderFailsTheExport() =
        on.emulatorTest {
            on.signIn("Ann")
            val db = on.session.firestore()
            val (byName, _) = plainList("By name", "b", "a")
            val (hand, added) = plainList("By hand", "a", "b", "c")
            startOrder(db, hand, added)
            db.document(orderPath(hand)).update(OrderPayloads.move(mapOf(added[2] to "1")).toFirestore()).await()
            check(items.add(hand, ItemFields("aa")) is ItemAdd.Added) // last, as it is not in the start
            db.waitForPendingWrites().await()
            on.signIn("Ann") // nothing in the copy
            val export = DataExport({ true }, FirestoreExportSource(on.session, membership)) { Instant.EPOCH }

            val done = export.prepare(ExportFormat.Csv) as ConnectionResult.Done
            val rows =
                (done.value as ExportOutcome.Ready)
                    .file.content
                    .trimEnd()
                    .split("\r\n")

            assertEquals(
                listOf("c", "a", "b", "aa").map { "By hand,plain,$it,false,," },
                rows.filter { it.startsWith("By hand,") },
            )
            assertEquals(listOf("a", "b").map { "By name,plain,$it,false,," }, rows.filter { byNameRow(it) })

            FirebaseEmulator.loadOrderUnreadableRules()
            assertEquals(ConnectionResult.Done(ExportOutcome.Failed), export.prepare(ExportFormat.Csv))
            on.session
                .firestore()
                .document("lists/$hand")
                .delete()
                .await()
            // The other list is in today's order, so its order document is not asked for.
            assertEquals(
                listOf(byName),
                (FirestoreExportSource(on.session, membership).read() as ExportRead.Lists).ids(),
            )
        }

    // trace: M2-270.7.1 ITEM-08.13
    @Test
    fun aListSetToMyOrderWithoutItsDocumentIsWrittenInTodaysOrder() =
        on.emulatorTest {
            on.signIn("Ann")
            val db = on.session.firestore()
            val (id, _) = plainList("By hand", "b", "a")
            // The project rules refuse a list in My order with no order document.
            FirebaseEmulator.loadAllowAllRules()
            db.document("lists/$id").update(ListPayloads.sort(ItemOrder.HAND.name).toFirestore()).await()
            val export = DataExport({ true }, FirestoreExportSource(on.session, membership)) { Instant.EPOCH }

            val done = export.prepare(ExportFormat.Csv) as ConnectionResult.Done

            assertEquals(
                listOf("a", "b").map { "By hand,plain,$it,false,," },
                (done.value as ExportOutcome.Ready)
                    .file.content
                    .trimEnd()
                    .split("\r\n")
                    .drop(1),
            )
        }

    // trace: M2-270.7.1 ITEM-08.13
    @Test
    fun anAddTheServerHasNotGotIsReadAsUnconfirmed() =
        on.emulatorTest {
            on.signIn("Ann")
            val (id, ids) = plainList("By hand", "a")
            startOrder(on.session.firestore(), id, ids)
            on.withLinkedPhone("Ann", framed = true) { phone ->
                phone.session
                    .firestore()
                    .document("lists/$id")
                    .get()
                    .await() // an add needs the list in the phone's copy
                val held = phone.link.holdToServer("Unsent")
                val added = FirestoreItems(phone.session, phone.auth) { YEAR }.add(id, ItemFields("Unsent"))
                held.held.await()
                val source = FirestoreExportSource(phone.session, FirestoreCurrentMembership(phone.session, phone.auth))

                val read = (source.read() as ExportRead.Lists).lists.single()
                held.release()

                assertEquals(setOf((added as ItemAdd.Added).id), read.unconfirmed)
            }
        }

    private fun byNameRow(row: String) = row.startsWith("By name,")

    private fun ExportRead.Lists.ids() = lists.map { it.list.id }

    // trace: M2-142
    @Test
    fun onTheInstanceASignOutTerminatedTheReadFailsAndThrowsNothing() =
        on.emulatorTest {
            on.signIn("Ann")
            val ending =
                object : CurrentMembership {
                    override fun current() =
                        flow {
                            val user = checkNotNull(membership.current().first())
                            on.session
                                .firestore()
                                .terminate()
                                .await() // the first step of a sign-out's clear(), not finished yet
                            emit(user)
                        }
                }

            assertEquals(ExportRead.Failed, FirestoreExportSource(on.session, ending).read())
        }

    // trace: M2-180.3

    /**
     * The export view model relies on this when it cancels its read at a sign-out: a source cancelled before its first
     * server query passes the cancellation on, and does not answer [ExportRead.Failed].
     */
    @Test
    fun aReadCancelledAtASignOutAnswersNothing() =
        on.emulatorTest {
            on.signIn("Ann")
            val asked = CompletableDeferred<Unit>()
            val never =
                object : CurrentMembership {
                    override fun current() =
                        flow {
                            emit(checkNotNull(membership.current().first()))
                        }.onEach {
                            asked.complete(Unit)
                            awaitCancellation()
                        }
                }
            var answered: ExportRead? = null
            coroutineScope {
                val read = launch { answered = FirestoreExportSource(on.session, never).read() }
                asked.await()
                on.auth.signOut()
                read.cancelAndJoin()
                assertTrue(read.isCancelled)
            }

            assertNull(answered)
        }

    private companion object {
        const val YEAR = 2026
    }
}
