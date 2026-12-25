package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.data.SecondPhone
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorFixture
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.MAX_PINS
import dk.bjarkebjarke.tally.domain.list.Pinning
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-197.1.2 LIST-05.4 LIST-05.5 LIST-05.7
// trace: M2-197.1.3 LIST-05.6

/**
 * M2-197.1.2 against the Auth and Firestore emulators (`ui` job) with the project's rules: my pinned lists in my own
 * users doc, as [FirestorePinnedLists] reads and writes them.
 */
@RunWith(AndroidJUnit4::class)
class PinnedListsEmulatorTest {
    private val on = HouseholdsEmulatorFixture()
    private val pins by lazy { FirestorePinnedLists(on.session, on.auth) }
    private val db get() = on.session.firestore()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    private val one = id('a')
    private val two = id('b')

    private fun id(of: Char) = of.toString().repeat(20)

    private fun ids(shown: List<TallyList>?) = shown.orEmpty().map { it.id }

    private suspend fun synced() = db.waitForPendingWrites().await()

    /** The stored `pinned` of [uid], as its signed-in owner reads it from the server. */
    private suspend fun stored(uid: String) = on.read("users/$uid")["pinned"]

    /** `users/{uid}.pinned` set to [value] past the rules: a shape no build writes. */
    private fun storePinned(
        uid: String,
        value: JSONObject,
    ) {
        val doc = JSONObject().put("name", EmulatorRest.document("users/$uid"))
        val update = doc.put("fields", JSONObject().put("pinned", value))
        val mask = JSONObject().put("fieldPaths", JSONArray(listOf("pinned")))
        EmulatorRest.commitAsAdmin(
            JSONObject().put("update", update).put("updateMask", mask),
            idempotent = true,
        )
    }

    private fun text(value: String) = JSONObject().put("stringValue", value)

    private fun array(vararg entries: JSONObject) =
        JSONObject().put("arrayValue", JSONObject().put("values", JSONArray(entries.toList())))

    @Test
    fun aPinAndAnUnpinShowAndReachTheServerAndLeaveTheRestOfTheDoc() =
        on.emulatorTest {
            val ann = on.signIn("Ann")
            assertEquals(emptySet<String>(), pins.pinned().first())
            assertEquals(Pinning.Sent, pins.pin(one))
            assertEquals(Pinning.Sent, pins.pin(two))
            assertEquals(setOf(one, two), pins.pinned().first())
            assertEquals(Pinning.Sent, pins.unpin(one))
            assertEquals(setOf(two), pins.pinned().first())
            synced()
            assertEquals(listOf(two), stored(ann))
            assertEquals(listOf(null, "Ann"), on.fields("users/$ann", "householdId", "name"))
        }

    @Test
    fun signedOutThereAreNoPinsAndAPinAndAnUnpinFail() =
        on.emulatorTest {
            on.signIn("Ann")
            assertEquals(Pinning.Sent, pins.pin(one))
            synced()
            on.auth.signOut()
            assertEquals(emptySet<String>(), pins.pinned().first())
            assertEquals(Pinning.Failed, pins.pin(two))
            assertEquals(Pinning.Failed, pins.unpin(one))
        }

    @Test
    fun offlineAPinAndAnUnpinShowAtOnceAndAreSentLater() =
        on.emulatorTest {
            val ann = on.signIn("Ann")
            pins.pinned().first()
            db.disableNetwork().await()
            assertEquals(Pinning.Sent, pins.pin(one))
            assertEquals(setOf(one), pins.pinned().first())
            assertEquals(Pinning.Sent, pins.pin(two))
            assertEquals(Pinning.Sent, pins.unpin(one))
            assertEquals(setOf(two), pins.pinned().first())
            db.enableNetwork().await()
            synced()
            assertEquals(listOf(two), stored(ann))
        }

    @Test
    fun twoPhonesPinOfflineAndBothPinsStay() =
        on.emulatorTest {
            val other = SecondPhone(on)
            try {
                val ann = on.signIn("Ann")
                assertEquals(ann, other.signIn("Ann"))
                val otherPins = FirestorePinnedLists(other.session, other.auth)
                pins.pinned().first()
                otherPins.pinned().first()
                db.disableNetwork().await()
                other.session
                    .firestore()
                    .disableNetwork()
                    .await()
                assertEquals(Pinning.Sent, pins.pin(one))
                assertEquals(Pinning.Sent, otherPins.pin(two))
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
                assertEquals(listOf(one, two), stored(ann))
                assertEquals(setOf(one, two), otherPins.pinned().first { it.size == 2 })
            } finally {
                other.tearDown()
            }
        }

    @Test
    fun aFieldOfAWrongTypeOrWithAWrongEntryReadsAsNone() =
        on.emulatorTest {
            val ann = on.signIn("Ann")
            storePinned(ann, text(one))
            assertEquals(one, stored(ann))
            assertEquals(emptySet<String>(), pins.pinned().first())
            storePinned(ann, array(text(one), text("short")))
            assertEquals(listOf(one, "short"), stored(ann))
            assertEquals(emptySet<String>(), pins.pinned().first())
        }

    @Test
    fun atTheLimitAPinIsRefusedBeforeAnythingIsQueued() =
        on.emulatorTest {
            val ann = on.signIn("Ann")
            val full = List(MAX_PINS) { "p$it".padEnd(20, 'x') }
            db.document("users/$ann").update("pinned", full).await()
            assertEquals(Pinning.Full, pins.pin(one))
            assertFalse(
                db
                    .document("users/$ann")
                    .get()
                    .await()
                    .metadata
                    .hasPendingWrites(),
            )
            assertEquals(Pinning.Sent, pins.pin(full.first())) // one that is pinned already
            assertEquals(Pinning.Sent, pins.unpin(full.first()))
            assertEquals(Pinning.Sent, pins.pin(one))
            synced()
            assertEquals(full.drop(1) + one, stored(ann))
        }

    @Test
    fun aPinQueuedBeforeTheAccountIsDeletedDoesNotBringTheDocBack() =
        on.emulatorTest {
            val ann = on.signIn("Ann")
            pins.pinned().first()
            db.disableNetwork().await()
            assertEquals(Pinning.Sent, pins.pin(one))
            EmulatorRest.commitAsAdmin(
                JSONObject().put("delete", EmulatorRest.document("users/$ann")),
                idempotent = true,
            )
            db.enableNetwork().await()
            synced()
            assertFalse(on.read("users/$ann").exists())
        }

    @Test
    fun aListNoLongerSharedKeepsItsPinAndIsPinnedWhenSharedAgain() =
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
            assertEquals(Pinning.Sent, pins.pin(listId))
            synced()

            // a failed overview (null) is not a list that is gone
            suspend fun sees(shown: Boolean) =
                lists.overview().first { it != null && (listId in ids(it.lists)) == shown }
            sees(true)
            on.signIn("Ann")
            assertEquals(ListSharing.Done, lists.stopSharing(listId))
            on.signIn("Bob")
            sees(false)
            assertEquals(setOf(listId), pins.pinned().first { it.isNotEmpty() })
            on.signIn("Ann")
            assertEquals(ListSharing.Done, lists.share(listId))
            on.signIn("Bob")
            sees(true)
            assertEquals(setOf(listId), pins.pinned().first { it.isNotEmpty() })
            assertEquals(listOf(listId), stored(bob))
        }

    // N11: a pin must not reload the lists, which follow the membership.
    @Test
    fun aPinDoesNotGiveTheMembershipAgainAndANewHouseholdDoes() =
        on.emulatorTest {
            val ann = on.signIn("Ann")
            val seen = Channel<CurrentUser?>(Channel.UNLIMITED)
            val membership = FirestoreCurrentMembership(on.session, on.auth).current()
            val following = launch { membership.collect { seen.send(it) } }
            try {
                assertEquals(CurrentUser(ann, null), seen.receive())
                assertEquals(Pinning.Sent, pins.pin(one))
                synced()
                pins.pinned().first { one in it }
                val home = on.member(on.households.create("Home"))
                // the next value is the household's: the pin gave none
                assertEquals(CurrentUser(ann, home), seen.receive())
            } finally {
                following.cancel()
            }
        }
}
