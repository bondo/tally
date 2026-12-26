package dk.bjarkebjarke.tally.data.household

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.domain.household.InviteLookup
import dk.bjarkebjarke.tally.domain.household.Membership
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-315 HH-01.1 HH-03.4

/**
 * M2-315 (review H-01 on #1207) against the Auth and Firestore emulators (`ui` job) with the project's rules: a Create
 * household or a Join that landed and whose answer was lost. Firestore runs the transaction again, which finds the
 * household the first run set: it is this one, not another. The negative case: a `householdId` left by a removal.
 */
@RunWith(AndroidJUnit4::class)
class LostAnswerEmulatorTest {
    private val on = HouseholdsEmulatorFixture()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    @Test
    fun aJoinWhoseAnswerWasLostIsJoined() =
        on.emulatorTest {
            val ann = on.signIn("Ann")
            val home = on.member(on.households.create("Home"))
            val code = checkNotNull(on.households.inviteCode(home))
            val bob = on.signIn("Bob")
            on.withLinkedPhone("Bob") { phone ->
                assertEquals(Membership.Member(home), phone.losingTheAnswer(bob) { households.join(code) })
            }
            assertEquals(mapOf(ann to listOf("owner", "Ann"), bob to listOf("member", "Bob")), on.members(home))
        }

    @Test
    fun aCreateWhoseAnswerWasLostIsCreated() =
        on.emulatorTest {
            val ann = on.signIn("Ann")
            on.withLinkedPhone("Ann") { phone ->
                val created = phone.losingTheAnswer(ann) { households.create("Home") }
                assertEquals(Membership.Member(checkNotNull(on.householdOf(ann))), created)
                assertEquals(mapOf(ann to listOf("owner", "Ann")), on.members(on.member(created)))
            }
        }

    @Test
    fun aMemberWhoJoinsWithAnotherInviteStaysAndTheInviteIsNotUsedUp() =
        on.emulatorTest {
            on.signIn("Ann")
            val home = on.member(on.households.create("Home"))
            val code = checkNotNull(on.households.inviteCode(home))
            val second = checkNotNull(on.households.inviteCode(home))
            on.signIn("Bob")
            assertEquals(Membership.Member(home), on.households.join(code))
            assertEquals(Membership.Member(home), on.households.join(second))
            on.signIn("Cat")
            assertEquals(InviteLookup.Open("Home"), on.households.invite(second))
        }

    @Test
    fun aRemovedMemberWhoseHouseholdIdIsLeftHasNotJoined() =
        on.emulatorTest {
            on.signIn("Ann")
            val home = on.member(on.households.create("Home"))
            val code = checkNotNull(on.households.inviteCode(home))
            val bob = on.signIn("Bob")
            assertEquals(Membership.Member(home), on.households.join(code))
            on.signIn("Ann")
            on.removeMember(home, bob)
            val next = checkNotNull(on.households.inviteCode(home))
            on.signIn("Bob")
            assertEquals(home, on.householdOf(bob))
            assertEquals(Membership.AlreadyInHousehold, on.households.join(next))
        }

    /**
     * What [write] ends with when the connection drops once the server holds the household of [uid], before its answer
     * arrives, and is back [DOWN_MS] later. Answers come [LATE_MS] late from the request that writes the member doc on.
     */
    private suspend fun LinkedPhone.losingTheAnswer(
        uid: String,
        write: suspend LinkedPhone.() -> Membership,
    ): Membership =
        coroutineScope {
            val sent = asItSends("members/$uid") { link.delayMs = LATE_MS }
            val written = async { write() }
            sent.await()
            withTimeout(LATE_MS) { while (on.householdOf(uid) == null) delay(POLL_MS) } // later, it could have arrived
            link.cut()
            link.delayMs = 0
            delay(DOWN_MS)
            link.restore()
            written.await()
        }

    private suspend fun HouseholdsEmulatorFixture.householdOf(uid: String) = read("users/$uid").getString("householdId")

    private companion object {
        /** Well over what the poll needs to see the write; nothing waits for it, as the cut drops the late answer. */
        const val LATE_MS = 30_000L
        const val DOWN_MS = 300L
        const val POLL_MS = 50L
    }
}
