package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.data.SecondPhone
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.FirestoreHouseholds
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.household.Removal
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.tasks.await
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-225 SYNC-02.4

/**
 * M2-225 (#790, R1-06) against the Auth and Firestore emulators (`ui` job) with the project's rules: a list Bob has
 * open on [on]'s phone while the household it is shared with changes and the list doc does not, so its listener tells
 * nothing. Ann owns the household, on a second phone.
 */
@RunWith(AndroidJUnit4::class)
class OpenListHouseholdEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val screen = OpenListAccessEmulatorTest()
    private val phone2 by lazy { SecondPhone(on) }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() {
        phone2.tearDown()
        on.tearDown()
    }

    /** [household] of Ann, Bob and Cleo, and the list [annsList] Ann shares with it. */
    private class Home(
        val household: String,
        val bob: String,
        val cleo: String,
        val annsList: String,
    )

    /** [block] with Bob signed in on [on]'s phone and Ann on [phone2]. */
    private fun atHome(block: suspend CoroutineScope.(Home) -> Unit) =
        on.emulatorTest {
            on.signIn("Ann")
            val household = on.member(on.households.create("Home"))
            val codes = List(2) { checkNotNull(on.households.inviteCode(household)) }
            val annsList = sharedList()
            val cleo = on.signIn("Cleo")
            assertEquals(Membership.Member(household), on.households.join(codes[0]))
            val bob = on.signIn("Bob")
            assertEquals(Membership.Member(household), on.households.join(codes[1]))
            phone2.signIn("Ann")
            block(Home(household, bob, cleo, annsList))
        }

    /** A new list of the user of [on]'s phone, shared with their household. */
    private suspend fun sharedList(): String {
        val lists = FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth))
        val listId = (lists.create(ListKind.PLAIN, "Groceries") as ListCreation.Created).id
        assertTrue(on.session.awaitPendingWrites())
        assertEquals(ListSharing.Done, lists.share(listId))
        return listId
    }

    /** Opens [listId] on Bob's phone, for [block]. */
    private suspend fun CoroutineScope.opened(
        listId: String,
        block: suspend OpenListAccessEmulatorTest.(MutableStateFlow<OpenList>) -> Unit,
    ) = with(screen) { opened(listId, FirestoreItems(on.session, on.auth)) { block(it) } }

    private suspend fun annRemoves(
        home: Home,
        uid: String,
    ) {
        val anns = FirestoreHouseholds(phone2.session, phone2.auth, on.names)
        assertEquals(Removal.Removed, anns.removeMember(home.household, uid))
    }

    /** Delete household's first write alone: the owner's phone lost its connection before the cleanup. */
    private fun softDelete(household: String) =
        EmulatorRest.commitAsAdmin(update("households/$household", "deleted" to bool(true)), idempotent = true)

    private fun bool(value: Boolean) = JSONObject().put("booleanValue", value)

    @Test
    fun aMemberRemovedWhileAListIsOpenLosesIt() =
        atHome { home ->
            opened(home.annsList) { shown ->
                shown.assertFollowsTheServer(home.annsList)
                annRemoves(home, home.bob)
                shown.until("access lost") { it == OpenList.AccessLost }
            }
        }

    @Test
    fun aHouseholdDeletedWhileAListIsOpenEndsItBeforeTheCleanup() =
        atHome { home ->
            opened(home.annsList) { shown ->
                shown.assertFollowsTheServer(home.annsList)
                softDelete(home.household)
                shown.until("access lost") { it == OpenList.AccessLost }
            }
        }

    @Test
    fun anotherMembersRemovalLeavesTheListOpen() =
        atHome { home ->
            opened(home.annsList) { shown ->
                shown.until("the list") { it is OpenList.Open }
                annRemoves(home, home.cleo)
                shown.assertFollowsTheServer(home.annsList)
            }
        }

    /** Its creator reads it without the household (LIST-01). */
    @Test
    fun aHouseholdDeletedLeavesItsCreatorsListOpen() =
        atHome { home ->
            val bobs = sharedList()
            opened(bobs) { shown ->
                shown.until("the list") { it is OpenList.Open }
                softDelete(home.household)
                shown.assertFollowsTheServer(bobs)
            }
        }

    /** The phone's copy names a household Bob is no longer in; the server's list one he is. */
    @Test
    fun aListOpenedOfflineAndSharedWithANewHouseholdMeanwhileStaysOpen() =
        atHome { home ->
            opened(home.annsList) { shown -> shown.until("the list") { it is OpenList.Open } }
            val db = on.session.firestore()
            db.disableNetwork().await()
            softDelete(home.household)
            val new = "household00000000002"
            EmulatorRest.commitAsAdmin(
                update("households/$new", "deleted" to bool(false), "name" to str("New"), "ownerUid" to str("ann")),
                update("households/$new/members/${home.bob}", "displayName" to str("Bob"), "role" to str("member")),
                update("lists/${home.annsList}", "sharedWith" to str(new)),
                idempotent = true,
            )
            opened(home.annsList) { shown ->
                shown.until("the phone's copy") { it is OpenList.Open }
                db.enableNetwork().await()
                shown.assertFollowsTheServer(home.annsList)
            }
        }
}
