package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.SecondPhone
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.FirestoreHouseholds
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.household.Removal
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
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

    /** What Bob's phone knows of the household, by the listeners the open list's names come from. */
    private class Known(
        val household: MutableStateFlow<HouseholdState?> = MutableStateFlow(null),
        val members: MutableStateFlow<Set<String>?> = MutableStateFlow(null),
    )

    /** Opens [listId] on Bob's phone, for [block]. */
    private suspend fun CoroutineScope.opened(
        listId: String,
        block: suspend OpenListAccessEmulatorTest.(MutableStateFlow<OpenList>) -> Unit,
    ) = with(screen) { opened(listId, FirestoreItems(on.session, on.auth)) { block(it) } }

    /** As [opened], with the names of [home] listened to first, as the app's screen does. */
    private suspend fun CoroutineScope.openedWithNames(
        home: Home,
        listId: String = home.annsList,
        block: suspend OpenListAccessEmulatorTest.(MutableStateFlow<OpenList>, Known) -> Unit,
    ) {
        val known = Known()
        val names =
            launch {
                launch { on.details.household(home.household).collect { known.household.value = it } }
                on.details.members(home.household).collect { all -> known.members.value = all?.map { it.uid }?.toSet() }
            }
        try {
            opened(listId) { shown -> block(shown, known) }
        } finally {
            names.cancelAndJoin()
        }
    }

    /** Till the phone knows the live household and its three members. */
    private suspend fun Known.untilLive() =
        withTimeout(WAIT_MS) {
            household.first { it is HouseholdState.Live }
            members.first { it?.size == MEMBERS }
        }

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

    /** The member doc of [uid] goes, and nothing else changes. */
    private fun deleteMember(
        household: String,
        uid: String,
    ) = EmulatorRest.commitAsAdmin(
        JSONObject().put("delete", EmulatorRest.document("households/$household/members/$uid")),
        idempotent = true,
    )

    private fun item(
        home: Home,
        name: String,
    ) = update("lists/${home.annsList}/items/another", "name" to str(name))

    private fun bool(value: Boolean) = JSONObject().put("booleanValue", value)

    @Test
    fun aMemberRemovedWhileAListIsOpenLosesIt() =
        atHome { home ->
            openedWithNames(home) { shown, known ->
                shown.assertFollowsTheServer(home.annsList)
                known.untilLive()
                annRemoves(home, home.bob)
                shown.until("access lost") { it == OpenList.AccessLost }
            }
        }

    /** The server can send the members without Bob before it refuses him; the emulator only does without the rules. */
    @Test
    fun aMembersAnswerWithoutTheUserEndsTheOpenList() =
        atHome { home ->
            opened(home.annsList) { shown ->
                shown.assertFollowsTheServer(home.annsList)
                FirebaseEmulator.loadAllowAllRules()
                deleteMember(home.household, home.bob)
                shown.until("access lost") { it == OpenList.AccessLost }
            }
        }

    /** A slow screen: the list's own refusal comes while it still takes the state the household's gave. */
    @Test
    fun aListRefusedRightAfterItsHouseholdEndsAtAccessLostAndThrowsNothing() =
        atHome { home ->
            EmulatorRest.commitAsAdmin(item(home, "Milk"), idempotent = true) // shows once both listeners are answered
            val states =
                withTimeout(2 * WAIT_MS) {
                    FirestoreItems(on.session, on.auth)
                        .open(home.annsList)
                        .onEach { state ->
                            if (state is OpenList.Open && state.items.size == 1) deleteMember(home.household, home.bob)
                            if (state == OpenList.AccessLost) {
                                val list = update("lists/${home.annsList}", "name" to str("Food"))
                                EmulatorRest.commitAsAdmin(list, item(home, "Bread"), idempotent = true)
                                with(screen) { on.session.untilDenied(home.annsList) }
                                delay(REFUSED_MS)
                            }
                        }.toList()
                }
            assertEquals(OpenList.AccessLost, states.last())
            assertEquals("$states", 1, states.count { it == OpenList.AccessLost })
        }

    /** The listeners on the household go with the connection, and come back with it. */
    @Test
    fun aMemberRemovedAfterALostConnectionCameBackLosesTheOpenList() =
        atHome { home ->
            val db = on.session.firestore()
            opened(home.annsList) { shown ->
                shown.until("the list") { it is OpenList.Open }
                db.disableNetwork().await()
                db.enableNetwork().await()
                shown.assertFollowsTheServer(home.annsList)
                annRemoves(home, home.bob)
                shown.until("access lost") { it == OpenList.AccessLost }
            }
        }

    @Test
    fun aHouseholdDeletedWhileAListIsOpenEndsItBeforeTheCleanup() =
        atHome { home ->
            openedWithNames(home) { shown, known ->
                shown.assertFollowsTheServer(home.annsList)
                known.untilLive()
                softDelete(home.household)
                shown.until("access lost") { it == OpenList.AccessLost }
            }
        }

    @Test
    fun anotherMembersRemovalLeavesTheListOpen() =
        atHome { home ->
            openedWithNames(home) { shown, known ->
                shown.until("the list") { it is OpenList.Open }
                known.untilLive()
                annRemoves(home, home.cleo)
                withTimeout(WAIT_MS) { known.members.first { it != null && home.cleo !in it } }
                shown.assertFollowsTheServer(home.annsList)
            }
        }

    /** The copy then lacks Bob, whom nobody removed. */
    @Test
    fun aListOpenedWithOnlyAnotherMemberInThePhonesCopyStaysOpen() =
        atHome { home ->
            on.read("households/${home.household}/members/${home.cleo}")
            opened(home.annsList) { shown ->
                shown.assertFollowsTheServer(home.annsList)
                // Not a read of the members, which would complete the copy: the listeners tell what it holds meanwhile
                repeat(2) { on.read("users/${home.bob}") }
                assertTrue("${shown.value}", shown.value is OpenList.Open)
            }
        }

    /** Its creator reads it without the household (LIST-01). */
    @Test
    fun aHouseholdDeletedLeavesItsCreatorsListOpen() =
        atHome { home ->
            val bobs = sharedList()
            openedWithNames(home, bobs) { shown, known ->
                shown.until("the list") { it is OpenList.Open }
                known.untilLive()
                softDelete(home.household)
                withTimeout(WAIT_MS) { known.household.first { it !is HouseholdState.Live } }
                shown.assertFollowsTheServer(bobs)
            }
        }

    /** The phone's copy names a household Bob is no longer in; the server's list one he is. */
    @Test
    fun aListOpenedOfflineAndSharedWithANewHouseholdMeanwhileStaysOpen() =
        atHome { home ->
            opened(home.annsList) { shown -> shown.until("the list") { it is OpenList.Open } }
            softDelete(home.household)
            on.read("households/${home.household}") // the phone knows of the deletion, not of the new household
            val db = on.session.firestore()
            db.disableNetwork().await()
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

    private companion object {
        const val WAIT_MS = 10_000L
        const val MEMBERS = 3
        const val REFUSED_MS = 500L // for the flow to pass the refusal on
    }
}
