package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toSet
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

// trace: M2-214.2

/** M2-214.2 (`ui` job): [FirestoreServerListIds] ends once no listener of its can answer any more. */
@RunWith(AndroidJUnit4::class)
class ServerListIdsEndEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }
    private val server by lazy { FirestoreServerListIds(on.session, on.auth) }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    @Test
    fun onATerminatedInstanceItEndsWithoutIds() =
        on.emulatorTest {
            on.signIn("Ann")
            on.session
                .firestore()
                .terminate()
                .await()
            val sent = FirestoreServerListIds(on.session, on.auth) { true } // the listener is reached, not the wait

            assertEquals(emptySet<Set<String>>(), withTimeoutOrNull(WAIT_MS) { sent.ids().toSet() })
        }

    @Test
    fun itEndsAfterTheIdsItGaveOnceEveryListenerIsRefused() =
        on.emulatorTest {
            on.signIn("Ann")
            on.member(on.households.create("Home"))
            val id = (lists.create(ListKind.PLAIN, "Films") as ListCreation.Created).id
            val answered = CompletableDeferred<Unit>()
            val all = async { server.ids().onEach { answered.complete(Unit) }.toSet() }
            withTimeout(WAIT_MS) { answered.await() }

            on.auth.signOut() // the rules refuse the users doc and both queries now

            val ended = withTimeoutOrNull(WAIT_MS) { all.await() }
            all.cancel()
            assertEquals(setOf(setOf(id)), ended)
        }

    @Test
    fun oneRefusedReadLeavesItOpenAndItAnswersOnceTheUsersDocNamesNoHousehold() =
        on.emulatorTest {
            on.signIn("Ann")
            val home = on.member(on.households.create("Home"))
            val code = checkNotNull(on.households.inviteCode(home))
            val bob = on.signIn("Bob")
            on.households.join(code)
            val own = (lists.create(ListKind.PLAIN, "Own") as ListCreation.Created).id
            assertTrue(on.session.awaitPendingWrites()) // the next sign-in drops what is not sent
            on.signIn("Ann")
            on.removeMember(home, bob)
            on.signIn("Bob") // the users doc still names the household; its lists are refused now
            val ids = async { server.ids().firstOrNull() }

            assertNull(withTimeoutOrNull(QUIET_MS) { ids.join() }) // null: the wait goes on
            assertTrue(on.start.clear(bob)) // the self-heal

            assertEquals(setOf(own), withTimeout(WAIT_MS) { ids.await() })
        }

    private companion object {
        const val WAIT_MS = 10_000L
        const val QUIET_MS = 3_000L
    }
}
