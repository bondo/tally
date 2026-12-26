package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.data.SecondPhone
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorFixture
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.domain.export.ExportRead
import dk.bjarkebjarke.tally.domain.list.Archiving
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListRename
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.MAX_ARCHIVED
import dk.bjarkebjarke.tally.domain.list.Pinning
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-199.1.2.2 LIST-06.3 LIST-06.4 LIST-06.5 LIST-06.6

/**
 * M2-199.1 against the Auth and Firestore emulators (`ui` job) with the project's rules: my archived lists in my own
 * users doc, as [FirestoreArchivedLists] reads and writes them.
 */
@RunWith(AndroidJUnit4::class)
class ArchivedListsEmulatorTest {
    private val on = HouseholdsEmulatorFixture()
    private val archive by lazy { FirestoreArchivedLists(on.session, on.auth) }
    private val pins by lazy { FirestorePinnedLists(on.session, on.auth) }
    private val db get() = on.session.firestore()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    private val one = "a".repeat(20)
    private val two = "b".repeat(20)

    private suspend fun synced() = db.waitForPendingWrites().await()

    private suspend fun stored(
        uid: String,
        field: String,
    ) = on.read("users/$uid")[field]

    @Test
    fun anArchiveTakesThePinOffAndBringBackDoesNotRestoreIt() =
        on.emulatorTest {
            val ann = on.signIn("Ann")
            assertEquals(emptySet<String>(), archive.archived().first())
            pins.pin(one)
            pins.pin(two)
            assertEquals(Archiving.Sent, archive.archive(one))
            assertEquals(setOf(one), archive.archived().first())
            assertEquals(setOf(two), pins.pinned().first())
            assertEquals(Archiving.Sent, archive.unarchive(one))
            assertEquals(emptySet<String>(), archive.archived().first())
            assertEquals(setOf(two), pins.pinned().first())
            synced()
            assertEquals(emptyList<String>(), stored(ann, "archived"))
            assertEquals(listOf(two), stored(ann, "pinned"))
            assertEquals(listOf(null, "Ann"), on.fields("users/$ann", "householdId", "name"))
        }

    @Test
    fun signedOutThereIsNoArchiveAndAnArchiveAndABringBackFail() =
        on.emulatorTest {
            on.signIn("Ann")
            assertEquals(Archiving.Sent, archive.archive(one))
            synced()
            on.auth.signOut()
            assertEquals(emptySet<String>(), archive.archived().first())
            assertEquals(Archiving.Failed, archive.archive(two))
            assertEquals(Archiving.Failed, archive.unarchive(one))
        }

    @Test
    fun twoPhonesArchiveOfflineAndBothStay() =
        on.emulatorTest {
            val other = SecondPhone(on)
            try {
                val ann = on.signIn("Ann")
                assertEquals(ann, other.signIn("Ann"))
                val otherArchive = FirestoreArchivedLists(other.session, other.auth)
                archive.archived().first()
                otherArchive.archived().first()
                db.disableNetwork().await()
                other.session
                    .firestore()
                    .disableNetwork()
                    .await()
                assertEquals(Archiving.Sent, archive.archive(one))
                assertEquals(setOf(one), archive.archived().first())
                assertEquals(Archiving.Sent, otherArchive.archive(two))
                db.enableNetwork().await()
                synced()
                other.session
                    .firestore()
                    .enableNetwork()
                    .await()
                other.session
                    .firestore()
                    .waitForPendingWrites()
                    .await()
                assertEquals(listOf(one, two), stored(ann, "archived"))
                assertEquals(setOf(one, two), otherArchive.archived().first { it.size == 2 })
            } finally {
                other.tearDown()
            }
        }

    // LIST-06.4: the pin of a phone that had not seen the archive leaves both marks in my record (N13).
    @Test
    fun bringBackLeavesTheListUnpinnedAfterAPinAndAnArchiveFromTwoPhones() =
        on.emulatorTest {
            val other = SecondPhone(on)
            try {
                val ann = on.signIn("Ann")
                assertEquals(ann, other.signIn("Ann"))
                val otherDb = other.session.firestore()
                val otherPins = FirestorePinnedLists(other.session, other.auth)
                otherPins.pinned().first()
                otherDb.disableNetwork().await()
                assertEquals(Archiving.Sent, archive.archive(one))
                synced()
                assertEquals(Pinning.Sent, otherPins.pin(one))
                otherDb.enableNetwork().await()
                otherDb.waitForPendingWrites().await()
                assertEquals(listOf(one), stored(ann, "archived"))
                assertEquals(listOf(one), stored(ann, "pinned"))
                assertEquals(Archiving.Sent, archive.unarchive(one))
                synced()
                assertEquals(emptyList<String>(), stored(ann, "archived"))
                assertEquals(emptyList<String>(), stored(ann, "pinned"))
            } finally {
                other.tearDown()
            }
        }

    @Test
    fun offlineAnArchiveTakesThePinOffAndABringBackShowsAtOnceAndBothAreSentLater() =
        on.emulatorTest {
            val ann = on.signIn("Ann")
            pins.pin(one)
            pins.pin(two)
            synced()
            db.disableNetwork().await()
            assertEquals(Archiving.Sent, archive.archive(one))
            assertEquals(Archiving.Sent, archive.archive(two))
            assertEquals(Archiving.Sent, archive.unarchive(two))
            assertEquals(setOf(one), archive.archived().first())
            assertEquals(emptySet<String>(), pins.pinned().first())
            db.enableNetwork().await()
            synced()
            assertEquals(listOf(one), stored(ann, "archived"))
            assertEquals(emptyList<String>(), stored(ann, "pinned"))
        }

    @Test
    fun anArchiveQueuedBeforeTheAccountIsDeletedDoesNotBringTheDocBack() =
        on.emulatorTest {
            val ann = on.signIn("Ann")
            archive.archived().first()
            db.disableNetwork().await()
            assertEquals(Archiving.Sent, archive.archive(one))
            EmulatorRest.commitAsAdmin(
                JSONObject().put("delete", EmulatorRest.document("users/$ann")),
                idempotent = true,
            )
            db.enableNetwork().await()
            synced()
            assertFalse(on.read("users/$ann").exists())
        }

    // N5: the id stays in my record while the list is not shared with me.
    @Test
    fun anArchivedListNoLongerSharedIsStillArchivedWhenSharedAgain() =
        on.emulatorTest {
            val lists = FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth))
            on.signIn("Ann")
            val home = on.member(on.households.create("Home"))
            val code = checkNotNull(on.households.inviteCode(home))
            val listId = (lists.create(ListKind.PLAIN, "Films") as ListCreation.Created).id
            synced()
            assertEquals(ListSharing.Done, lists.share(listId))
            val bob = on.signIn("Bob")
            on.member(on.households.join(code))
            assertEquals(Archiving.Sent, archive.archive(listId))
            synced()

            // a failed overview (null) is not a list that is gone
            suspend fun sees(shown: Boolean) =
                lists.overview().first { read -> read != null && read.lists.any { it.id == listId } == shown }
            sees(true)
            on.signIn("Ann")
            assertEquals(ListSharing.Done, lists.stopSharing(listId))
            on.signIn("Bob")
            sees(false)
            assertEquals(setOf(listId), archive.archived().first { it.isNotEmpty() })
            on.signIn("Ann")
            assertEquals(ListSharing.Done, lists.share(listId))
            on.signIn("Bob")
            sees(true)
            assertEquals(setOf(listId), archive.archived().first { it.isNotEmpty() })
            assertEquals(listOf(listId), stored(bob, "archived"))
        }

    @Test
    fun atTheLimitAnArchiveIsRefusedBeforeAnythingIsQueuedAndThePinStays() =
        on.emulatorTest {
            val ann = on.signIn("Ann")
            val full = List(MAX_ARCHIVED) { "p$it".padEnd(20, 'x') }
            db.document("users/$ann").update("archived", full, "pinned", listOf(one)).await()
            assertEquals(Archiving.Full, archive.archive(one))
            assertFalse(
                db
                    .document("users/$ann")
                    .get()
                    .await()
                    .metadata
                    .hasPendingWrites(),
            )
            assertEquals(Archiving.Sent, archive.archive(full.first())) // one that is archived already
            assertEquals(Archiving.Sent, archive.unarchive(full.first()))
            assertEquals(Archiving.Sent, archive.archive(one))
            synced()
            assertEquals(full.drop(1) + one, stored(ann, "archived"))
            assertEquals(emptyList<String>(), stored(ann, "pinned"))
        }

    @Test
    fun aChangeByAnotherMemberLeavesMyListArchivedAndTheExportStillHasIt() =
        on.emulatorTest {
            val membership = FirestoreCurrentMembership(on.session, on.auth)
            val lists = FirestoreLists(on.session, on.auth, membership)
            on.signIn("Ann")
            val home = on.member(on.households.create("Home"))
            val code = checkNotNull(on.households.inviteCode(home))
            val listId = (lists.create(ListKind.PLAIN, "Films") as ListCreation.Created).id
            synced()
            assertEquals(ListSharing.Done, lists.share(listId))
            val bob = on.signIn("Bob")
            on.member(on.households.join(code))
            assertEquals(Archiving.Sent, archive.archive(listId))
            synced()
            on.signIn("Ann")
            lists.overview().first { read -> read?.lists.orEmpty().any { it.id == listId } } // rename reads the cache
            assertEquals(ListRename.Renamed, lists.rename(listId, "Films to see"))
            synced()
            on.signIn("Bob")
            lists.overview().first { read -> read?.lists.orEmpty().any { it.name == "Films to see" } }
            assertEquals(listOf(listId), stored(bob, "archived"))
            assertEquals(setOf(listId), archive.archived().first { it.isNotEmpty() })
            val export = FirestoreExportSource(on.session, membership).read() as ExportRead.Lists
            assertEquals(listOf(listId), export.lists.map { it.list.id })
        }
}
