package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-175

/**
 * M2-175 (`ui` job) against the Auth and Firestore emulators with the project's rules: [FirestoreServerListIds] answers
 * with every visible list only when the server has, so offline or after a refused read it says nothing.
 */
@RunWith(AndroidJUnit4::class)
class ServerListIdsEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }
    private val server by lazy { FirestoreServerListIds(on.session, on.auth) }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    private suspend fun create(name: String) = (lists.create(ListKind.PLAIN, name) as ListCreation.Created).id

    private suspend fun answered(expected: Set<String>) =
        assertEquals(expected, withTimeout(WAIT_MS) { server.ids().first { it == expected } })

    private suspend fun silent() = assertNull(withTimeoutOrNull(QUIET_MS) { server.ids().firstOrNull() })

    @Test
    fun theIdsAreTheOwnListsAndThoseSharedWithTheHousehold() =
        on.emulatorTest {
            on.signIn("Ann")
            val home = on.member(on.households.create("Home"))
            val code = checkNotNull(on.households.inviteCode(home))
            val shared = create("Shared")
            assertEquals(ListSharing.Done, lists.share(shared))
            create("Private")
            on.signIn("Bob")
            on.households.join(code)
            val own = create("Own")

            answered(setOf(own, shared))
        }

    @Test
    fun offlineItSaysNothingAlsoWithEveryListCached() =
        on.emulatorTest {
            on.signIn("Ann")
            val id = create("Films")
            answered(setOf(id))
            on.session
                .firestore()
                .disableNetwork()
                .await()

            silent()

            on.session
                .firestore()
                .enableNetwork()
                .await()
            answered(setOf(id))
        }

    @Test
    fun aRefusedSharedReadSaysNothing() =
        on.emulatorTest {
            on.signIn("Ann")
            val home = on.member(on.households.create("Home"))
            val code = checkNotNull(on.households.inviteCode(home))
            val bob = on.signIn("Bob")
            on.households.join(code)
            val own = create("Own")
            answered(setOf(own))
            on.signIn("Ann")
            on.removeMember(home, bob)
            on.signIn("Bob") // the users doc still names the household; its lists are refused now

            val db = on.session.firestore()
            val sharedRead = db.collection("lists").whereEqualTo("sharedWith", home).get(Source.SERVER)
            assertTrue(runCatching { sharedRead.await() }.isFailure)
            silent()
        }

    @Test
    fun onATerminatedInstanceItSaysNothingAndThrowsNothing() =
        on.emulatorTest {
            on.signIn("Ann")
            on.session
                .firestore()
                .terminate()
                .await()

            silent()
        }

    private companion object {
        const val WAIT_MS = 10_000L
        const val QUIET_MS = 3_000L
    }
}
