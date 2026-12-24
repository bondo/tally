package dk.bjarkebjarke.tally.data.household

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorFixture.EndsBeforeTheClear
import dk.bjarkebjarke.tally.data.list.FirestoreLists
import dk.bjarkebjarke.tally.domain.household.Deletion
import dk.bjarkebjarke.tally.domain.household.HouseholdStart
import dk.bjarkebjarke.tally.domain.household.Leaving
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.household.SelfHealNotices
import dk.bjarkebjarke.tally.domain.household.UNSHARE_PAGE
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.tasks.await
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

// trace: M2-22 HH-05.2 HH-06.1 HH-06.6 HH-06.8

/**
 * M2-22 against the Auth and Firestore emulators (`ui` job) with the project's rules: the list parts of Leave and the
 * self-heal (PLAN 3.1 Leave, users/{uid} self-heal order, Delete household). The user's own lists shared with the
 * household are unshared, in pages, before the Leave batch, before P6 and the clear, and before the owner's clear after
 * the cleanup, and once more after the Leave batch (M2-147); a process that ends after the unshare is resumed;
 * afterwards the others no longer read those lists. The users and helpers of [HouseholdsEmulatorFixture] are the
 * fixture.
 */
@RunWith(AndroidJUnit4::class)
class LeaveListsEmulatorTest {
    private val on = HouseholdsEmulatorFixture()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    private fun fixture(block: suspend HouseholdsEmulatorFixture.() -> Unit) = on.emulatorTest { on.block() }

    // trace: M2-76
    @Test
    fun leaveUnsharesTheLeaversListsInPagesBeforeItsBatchAndTheOthersNoLongerReadThem() =
        fixture {
            val home = withBob(bobShares = UNSHARE_PAGE + 1) // more than one page
            val private = created("Private")
            signIn("Ann")
            assertTrue(home.bobs.all { readable(it) })

            signIn("Bob")
            assertEquals(Leaving.Left, households.leave(home.id))
            assertEquals(List(home.bobs.size + 1) { null }, sharedWith(home.bobs + private))
            signIn("Ann")
            assertFalse(home.bobs.any { readable(it) })
            assertEquals(listOf(home.id), sharedWith(home.anns)) // only the leaver's lists
        }

    /** What an unshare's page that has [listId] holds, for [LinkedPhone.asItSends] (the queries before it do not). */
    private fun page(listId: String) = "/lists/$listId"

    // trace: M2-147 HH-05.2
    @Test
    fun aListSharedFromASecondPhoneBetweenTheUnshareAndTheLeaveBatchIsPrivateAfterTheLeave() =
        fixture {
            val home = withBob(bobShares = 1)
            val late = created("Late")
            withLinkedPhone("Bob") { phone ->
                val shared =
                    phone.asItSends(page(home.bobs.single())) { assertEquals(ListSharing.Done, lists.share(late)) }
                assertEquals(Leaving.Left, phone.households.leave(home.id))
                shared.await() // the rules let it through: Bob was still a member
            }
            assertEquals(listOf(null, null), sharedWith(home.bobs + late))
            signIn("Ann")
            assertFalse(readable(late))
            assertEquals(listOf(home.id), sharedWith(home.anns)) // only the leaver's lists
        }

    // trace: M2-147 HH-05.2
    @Test
    fun aListDeletedDuringTheUnshareAfterTheLeaveBatchLeavesNoOtherListShared() =
        fixture {
            val home = withBob(bobShares = 1)
            val late = List(2) { created("Late $it") } // on one page, which the deleted one denies as a whole
            withLinkedPhone("Bob") { phone ->
                val deleted = CompletableDeferred<Unit>()
                val shared =
                    phone.asItSends(page(home.bobs.single())) {
                        late.forEach { assertEquals(ListSharing.Done, lists.share(it)) }
                        phone.link.beforeSending(page(late.first())) {
                            deleteAsTheResume(late.first())
                            deleted.complete(Unit)
                        }
                    }
                assertEquals(Leaving.Left, phone.households.leave(home.id))
                shared.await()
                deleted.await()
            }
            assertEquals(listOf(null), sharedWith(late.drop(1)))
        }

    // trace: M2-147
    @Test
    fun aLeaveWhoseUnshareAfterTheBatchIsDeniedHasStillLeft() =
        fixture {
            val home = withBob(bobShares = 1)
            val late = created("Late")
            withLinkedPhone("Bob") { phone ->
                val shared =
                    phone.asItSends(page(home.bobs.single())) {
                        assertEquals(ListSharing.Done, lists.share(late))
                        schemaVersion(late, JSONObject().put("stringValue", "1")) // the rules deny its update
                    }
                assertEquals(Leaving.Left, phone.households.leave(home.id))
                shared.await()
            }
            assertEquals(listOf(home.id), sharedWith(listOf(late))) // the accepted residual of PLAN 3.1 Leave
            assertNull(read("users/${home.bob}")["householdId"])
        }

    // trace: M2-147
    @Test
    fun aLeaveThatLosesTheConnectionAfterItsBatchHasStillLeft() =
        fixture {
            val home = withBob(bobShares = 1)
            val db = session.firestore()
            names.onDelete = { db.disableNetwork().await() } // after the batch, before the second unshare's query
            assertEquals(Leaving.Left, withTimeoutOrNull(3_000) { households.leave(home.id) })
            db.enableNetwork().await()
            assertNull(read("users/${home.bob}")["householdId"])
        }

    @Test
    fun aLeaveWhoseBatchIsDeniedAfterTheUnshareLeavesPrivateListsAndTheSelfHealEndsIt() =
        fixture {
            val home = withBob(bobShares = 2)
            assertFalse(start.unshareOwnLists(home.ann, home.id)) // only the signed-in user's own lists
            names.onSave = {
                // after the Leave's household read: the owner removes Bob, so its batch is denied
                val member = "households/${home.id}/members/${home.bob}"
                EmulatorRest.commitAsAdmin(JSONObject().put("delete", EmulatorRest.document(member)))
            }
            assertEquals(Leaving.NotMember, households.leave(home.id)) // the next try reads the household refused
            assertEquals(listOf(null, null), sharedWith(home.bobs)) // unshared before the denied batch
            assertEquals(home.id, read("users/${home.bob}")["householdId"])
            signIn("Ann")
            assertFalse(home.bobs.any { readable(it) })
            assertEquals(Leaving.Owner, households.leave(home.id)) // refused before any unshare
            assertEquals(listOf(home.id), sharedWith(home.anns))

            signIn("Bob")
            heal(start) { it is HouseholdNotice.Removed }
            assertNull(read("users/${home.bob}")["householdId"])
        }

    @Test
    fun aRemovedMembersSelfHealUnsharesBeforeTheClearAndAStartThatEndedBetweenResumes() =
        fixture {
            val home = withBob(bobShares = 2)
            signIn("Ann")
            removeMember(home.id, home.bob)
            assertTrue(home.bobs.all { readable(it) }) // until Bob's self-heal (M2-23 adds the owner's unshare)

            signIn("Bob")
            heal(EndsBeforeTheClear(start)) { it is HouseholdNotice.Removed }
            assertEquals(listOf(null, null), sharedWith(home.bobs))
            assertEquals(home.id, read("users/${home.bob}")["householdId"]) // kept for the next start
            signIn("Ann")
            assertFalse(home.bobs.any { readable(it) })

            signIn("Bob")
            heal(start) { it is HouseholdNotice.Removed }
            assertNull(read("users/${home.bob}")["householdId"])
        }

    @Test
    fun underAnotherOwnersTombstoneTheSelfHealUnsharesBeforeP6AndTheClearAndResumes() =
        fixture {
            val home = withBob(bobShares = 2)
            signIn("Ann")
            softDelete(home.id)

            signIn("Bob")
            heal(EndsBeforeTheClear(start)) { it is HouseholdNotice.HouseholdDeleted }
            assertEquals(listOf(null, null), sharedWith(home.bobs)) // HH-06.6: Bob's own again
            assertFalse(read("households/${home.id}/members/${home.bob}").exists()) // P6 after the unshare
            assertEquals(home.id, read("users/${home.bob}")["householdId"])
            heal(start) { it is HouseholdNotice.HouseholdDeleted }
            assertNull(read("users/${home.bob}")["householdId"])
        }

    @Test
    fun theOwnersDeleteHouseholdClearsOnlyAfterItsUnshareAndTheResumedCleanupUnsharesBeforeTheClear() =
        fixture {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val anns = shared(2)
            schemaVersion(anns.first(), JSONObject().put("stringValue", "1")) // the rules deny its update (listInts)
            assertEquals(Deletion.Deleted, households.deleteHousehold(home))
            assertEquals(home, read("users/$ann")["householdId"]) // the unshare was denied, so no clear came after it
            schemaVersion(anns.first(), JSONObject().put("integerValue", "1"))
            // the next start: the unshare, then the clear
            assertNull(SelfHealNotices(start, names, on.appScope).startCheck())
            assertEquals(listOf(null, null), sharedWith(anns))
            assertNull(read("users/$ann")["householdId"])

            val away = member(households.create("Away"))
            val again = shared(1)
            softDelete(away) // the process ends right after the soft delete
            assertNull(SelfHealNotices(EndsBeforeTheClear(start), names, on.appScope).startCheck())
            assertEquals(listOf(null), sharedWith(again)) // after the cleanup, before the clear
            assertEquals(away, read("users/$ann")["householdId"])
            assertNull(SelfHealNotices(start, names, on.appScope).startCheck()) // the next start: the clear
            assertNull(read("users/$ann")["householdId"])
        }

    // trace: M2-173.1 HH-06.6
    @Test
    fun aListDeletedDuringTheOwnersUnshareDoesNotStopTheClearAfterADeleteHousehold() =
        fixture {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val anns = shared(2)
            withLinkedPhone("Ann") { phone ->
                val deleted = phone.asItSends(page(anns.first())) { deleteAsTheResume(anns.first()) }
                assertEquals(Deletion.Deleted, phone.households.deleteHousehold(home))
                deleted.await()
            }
            assertEquals(listOf(null), sharedWith(anns.drop(1)))
            assertNull(read("users/$ann")["householdId"])
        }

    /** Ann's household [id] with one list of hers ([anns]) and [bobs] of Bob's shared with it; Bob signed in. */
    private class Home(
        val id: String,
        val ann: String,
        val bob: String,
        val anns: List<String>,
        val bobs: List<String>,
    )

    private suspend fun HouseholdsEmulatorFixture.withBob(bobShares: Int): Home {
        val ann = signIn("Ann")
        val id = member(households.create("Home"))
        val code = checkNotNull(households.inviteCode(id))
        val anns = shared(1)
        val bob = signIn("Bob")
        assertEquals(Membership.Member(id), households.join(code))
        return Home(id, ann, bob, anns, shared(bobShares))
    }

    /** [count] new lists of the signed-in user, each shared with their household. */
    private suspend fun HouseholdsEmulatorFixture.shared(count: Int): List<String> {
        val ids = List(count) { created("Shared $it") }
        ids.forEach { assertEquals(ListSharing.Done, lists.share(it)) }
        return ids
    }

    /** A new private list of the signed-in user, on the server. */
    private suspend fun HouseholdsEmulatorFixture.created(name: String): String {
        val id = (lists.create(ListKind.PLAIN, name) as ListCreation.Created).id
        session.firestore().waitForPendingWrites().await()
        return id
    }

    /** Each list's `sharedWith`, read from the server by its signed-in creator. */
    private suspend fun HouseholdsEmulatorFixture.sharedWith(ids: List<String>) =
        ids.map { read("lists/$it")["sharedWith"] }

    /** Whether the rules let the signed-in user read the list [id] from the server. */
    private suspend fun HouseholdsEmulatorFixture.readable(id: String) =
        runCatching {
            session
                .firestore()
                .document("lists/$id")
                .get(Source.SERVER)
                .await()
        }.isSuccess

    /** A start over [start] whose notice [expected] allows, acknowledged. */
    private suspend fun HouseholdsEmulatorFixture.heal(
        start: HouseholdStart,
        expected: (HouseholdNotice?) -> Boolean,
    ) = SelfHealNotices(start, names, on.appScope).run {
        assertTrue(expected(startCheck()))
        acknowledge()
    }
}
