package dk.bjarkebjarke.tally.data.household

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.data.account.FirestoreProfileRepository
import dk.bjarkebjarke.tally.domain.household.Membership
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-228

/**
 * M2-228 (#1453) against the Auth and Firestore emulators (`ui` job) with the project's rules: a Create household or a
 * Join right after the name step, while the name is still queued on the phone, waits for it. With no connection it ends
 * as it did before, with nothing written.
 */
@RunWith(AndroidJUnit4::class)
class QueuedNameEmulatorTest {
    private val on = HouseholdsEmulatorFixture()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    @Test
    fun aCreateDoesNotOvertakeTheQueuedName() =
        on.emulatorTest {
            val ann = on.signIn("Ann", nameSaved = false)
            on.withLinkedPhone("Ann", framed = true) { phone ->
                val created = phone.behindTheName { households.create("Home") }
                val home = on.member(created)
                assertEquals(listOf(home, NAME), on.fields("users/$ann", "householdId", "name"))
            }
        }

    @Test
    fun aJoinDoesNotOvertakeTheQueuedName() =
        on.emulatorTest {
            on.signIn("Bob")
            val home = on.member(on.households.create("Home"))
            val code = checkNotNull(on.households.inviteCode(home))
            val ann = on.signIn("Ann", nameSaved = false)
            on.withLinkedPhone("Ann", framed = true) { phone ->
                assertEquals(Membership.Member(home), phone.behindTheName { households.join(code) })
                assertEquals(listOf(home, NAME), on.fields("users/$ann", "householdId", "name"))
            }
        }

    @Test
    fun aCreateWithNoConnectionEndsFailedAndLeavesNothingQueued() =
        on.emulatorTest {
            val ann = on.signIn("Ann", nameSaved = false)
            on.withLinkedPhone("Ann") { phone ->
                phone.link.cut()
                phone.saveName()
                assertEquals(Membership.Failed, withTimeout(GIVE_UP_MS) { phone.households.create("Home") })
                phone.reconnected()
                assertEquals(listOf(null, NAME), on.fields("users/$ann", "householdId", "name"))
                on.member(phone.households.create("Home"))
            }
        }

    @Test
    fun aJoinWithNoConnectionEndsFailedAndKeepsTheInvite() =
        on.emulatorTest {
            on.signIn("Bob")
            val home = on.member(on.households.create("Home"))
            val code = checkNotNull(on.households.inviteCode(home))
            val ann = on.signIn("Ann", nameSaved = false)
            on.withLinkedPhone("Ann") { phone ->
                phone.link.cut()
                phone.saveName()
                assertEquals(Membership.Failed, withTimeout(GIVE_UP_MS) { phone.households.join(code) })
                phone.reconnected()
                assertEquals(listOf(null, NAME), on.fields("users/$ann", "householdId", "name"))
                assertEquals(Membership.Member(home), phone.households.join(code))
            }
        }

    /** The name step, as the app's: the write is queued and not waited for. */
    private suspend fun LinkedPhone.saveName() = FirestoreProfileRepository(session, auth).saveName(NAME)

    /** What [write] ends with when the name saved just before it is held on its way, and sent [HELD_MS] later. */
    private suspend fun LinkedPhone.behindTheName(write: suspend LinkedPhone.() -> Membership): Membership =
        coroutineScope {
            val name = link.holdToServer(NAME)
            saveName()
            name.held.await() // before the write, so its wait for the queue does not count the first connection
            val written = async { write() }
            delay(HELD_MS)
            assertFalse("ended before the name was sent", written.isCompleted)
            name.release()
            written.await()
        }

    private companion object {
        const val NAME = "Queued-Ann"

        /** Well over what the server's refusal takes, and well under the wait for queued writes. */
        const val HELD_MS = 1_500L
        const val GIVE_UP_MS = 20_000L
    }
}
