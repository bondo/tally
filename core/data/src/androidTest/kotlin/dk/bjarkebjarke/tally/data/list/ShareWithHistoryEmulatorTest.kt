package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorFixture
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.data.household.withLinkedPhone
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M3-12 ITEM-06.6
// trace: M2-335 VIS-02.1

/**
 * M3-12 on the emulators (`ui` job) with the project's rules: Ann shares a list whose changes are logged (M3.md H10,
 * H13). No app writes the log yet (M3-15.1), so the test does, as Ann and by the rules.
 */
@RunWith(AndroidJUnit4::class)
class ShareWithHistoryEmulatorTest {
    private val on = HouseholdsEmulatorFixture()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }
    private lateinit var home: String
    private lateinit var code: String
    private lateinit var id: String
    private lateinit var item: String

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    @Test
    fun theOthersReadOnlyWhatChangedSinceTheShareAndTheCreatorAll() =
        onAnnsList {
            startHistory()
            rename("Milk", "Oat milk")
            val started = historyFrom()

            assertEquals(ListSharing.Done, lists.share(id))
            assertEquals(listOf(home, true), on.fields("lists/$id", "sharedWith", PRIVATE))
            assertTrue(historyFrom() > started)
            assertEquals(historyFrom(), on.read("lists/$id").getTimestamp("updatedAt"))
            rename("Oat milk", "Soy milk")
            assertEquals(listOf("Oat milk", "Soy milk"), namesSince(createdAt()))

            on.signIn("Bob")
            assertEquals(Membership.Member(home), on.households.join(code))
            assertEquals(listOf("Soy milk"), namesSince(historyFrom()))
            assertDenied { namesSince(createdAt()) }
        }

    @Test
    fun aSecondShareHidesWhatChangedInTheFirstOneAndBetween() =
        onAnnsList {
            startHistory()
            assertEquals(ListSharing.Done, lists.share(id))
            rename("Milk", "Oat milk")
            val first = historyFrom()
            assertEquals(ListSharing.Done, lists.stopSharing(id))
            // a stop sharing leaves both as they are
            assertEquals(listOf(null, first, true), on.fields("lists/$id", "sharedWith", "historyFrom", PRIVATE))
            rename("Oat milk", "Rye milk")

            assertEquals(ListSharing.Done, lists.share(id))
            assertEquals(listOf(home, true), on.fields("lists/$id", "sharedWith", PRIVATE))
            assertTrue(historyFrom() > first)

            on.signIn("Bob")
            assertEquals(Membership.Member(home), on.households.join(code))
            assertEquals(emptyList<String>(), namesSince(historyFrom()))
            assertDenied { namesSince(first) }
        }

    /** Started after the list was read at the tap, as by another phone: the share goes by the read it is sent with. */
    @Test
    fun aHistoryThatStartsBeforeTheShareIsSentIsHiddenByIt() =
        onAnnsList {
            val current = FirestoreCurrentMembership(on.session, on.auth)
            val late =
                object : CurrentMembership {
                    override fun current() = current.current().onStart { startHistory() }
                }
            assertEquals(ListSharing.Done, FirestoreLists(on.session, on.auth, late).share(id))
            assertEquals(listOf(home, true), on.fields("lists/$id", "sharedWith", PRIVATE))
            assertEquals(historyFrom(), on.read("lists/$id").getTimestamp("updatedAt"))
        }

    /** Started after that read (R1-03 of #1814); the next share reads it again. */
    @Test
    fun aHistoryThatStartsAsTheShareIsSentRefusesItAndTheNextOneHidesIt() =
        onAnnsList {
            on.withLinkedPhone("Ann") { phone ->
                val started = phone.asItSends("sharedWith") { startHistory() }
                val current = FirestoreCurrentMembership(phone.session, phone.auth)
                assertEquals(ListSharing.Failed, FirestoreLists(phone.session, phone.auth, current).share(id))
                started.await()
            }
            assertEquals(listOf(null, null), on.fields("lists/$id", "sharedWith", PRIVATE))
            val started = historyFrom()

            assertEquals(ListSharing.Done, lists.share(id))
            assertEquals(listOf(home, true), on.fields("lists/$id", "sharedWith", PRIVATE))
            assertTrue(historyFrom() > started)
        }

    /** As by every version before: the rules refuse the two keys there. */
    @Test
    fun aListWithoutAHistoryIsSharedWithoutOne() =
        onAnnsList {
            assertEquals(ListSharing.Done, lists.share(id))
            val list = on.read("lists/$id")
            assertEquals(home, list["sharedWith"])
            assertFalse(list.contains("historyFrom"))
            assertFalse(list.contains(PRIVATE))
        }

    /** [block] with Ann, her household, and her private list with one item, Milk. */
    private fun onAnnsList(block: suspend () -> Unit) =
        on.emulatorTest {
            on.signIn("Ann")
            home = on.member(on.households.create("Home"))
            code = checkNotNull(on.households.inviteCode(home))
            id = (lists.create(ListKind.PLAIN, "Films") as ListCreation.Created).id
            item = (FirestoreItems(on.session, on.auth).add(id, ItemFields("Milk")) as ItemAdd.Added).id
            assertTrue(on.session.awaitPendingWrites())
            block()
        }

    private suspend fun startHistory() {
        val now = FieldValue.serverTimestamp()
        doc("lists/$id").update("historyFrom", now, "updatedAt", now).await()
        log().set(mapOf("uid" to on.auth.uid, "since" to now)).await()
    }

    /** Ann's rename of the item with its entry in her log, in one batch (M3.md H7). */
    private suspend fun rename(
        from: String,
        to: String,
    ) {
        val now = FieldValue.serverTimestamp()
        val entry = mapOf("item" to item, "before" to mapOf("name" to from), "after" to mapOf("name" to to))
        on.session
            .firestore()
            .batch()
            .update(doc("lists/$id/items/$item"), "name", to, "updatedAt", now, "updatedBy", on.auth.uid)
            .set(changes().document(), entry + mapOf("at" to now, "base" to null))
            .commit()
            .await()
    }

    /** The new names in Ann's log from [start] on, oldest first, as the signed-in user reads them. */
    private suspend fun namesSince(start: Timestamp) =
        changes()
            .whereGreaterThanOrEqualTo("at", start)
            .orderBy("at")
            .get(Source.SERVER)
            .await()
            .map { it["after.name"] }

    private suspend fun assertDenied(read: suspend () -> Unit) {
        val denied = runCatching { read() }.exceptionOrNull() as? FirebaseFirestoreException
        assertEquals(PERMISSION_DENIED, denied?.code)
    }

    private fun changes() = log().collection("changes")

    private fun doc(path: String) = on.session.firestore().document(path)

    private suspend fun historyFrom() = checkNotNull(on.read("lists/$id").getTimestamp("historyFrom"))

    private suspend fun createdAt() = checkNotNull(on.read("lists/$id").getTimestamp("createdAt"))

    private fun log() = doc("lists/$id/history/annsLog0000000000000")

    private companion object {
        const val PRIVATE = "historyPrivate"
    }
}
