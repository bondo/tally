package dk.bjarkebjarke.tally.data.household

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.domain.household.HouseholdNameCopy
import dk.bjarkebjarke.tally.domain.household.HouseholdStart
import dk.bjarkebjarke.tally.domain.household.Invites
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.household.SelfHealNotices
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M1-35.2.1 HH-06.1

/**
 * M1-35.2.1 (#281) against the Auth and Firestore emulators (`ui` job) with the project's rules: a plain member's
 * self-heal under a tombstone deletes their own invites, open and expired, before the member doc (PLAN 3.1 Delete
 * household, users/{uid} self-heal order), over [FirestoreHouseholdStart] and the users of [HouseholdsEmulatorFixture].
 */
@RunWith(AndroidJUnit4::class)
class SelfHealInvitesEmulatorTest {
    private val on = HouseholdsEmulatorFixture()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    private fun fixture(block: suspend HouseholdsEmulatorFixture.() -> Unit) = on.emulatorTest { on.block() }

    /** The state after the owner's soft delete: Bob has an open and an expired invite, Cat and Ann each one. */
    private suspend fun HouseholdsEmulatorFixture.tombstoneWithInvites(): Seeded {
        val ann = signIn("Ann")
        val home = member(households.create("Home"))
        val toBob = checkNotNull(households.inviteCode(home))
        val toCat = checkNotNull(households.inviteCode(home))
        val bob = signIn("Bob")
        assertEquals(Membership.Member(home), households.join(toBob))
        val bobOpen = checkNotNull(households.inviteCode(home))
        val real = now
        now = real - Invites.LIFETIME_MS - 1 // created long ago: expired now
        val bobExpired = checkNotNull(households.inviteCode(home))
        now = real
        val cat = signIn("Cat")
        assertEquals(Membership.Member(home), households.join(toCat))
        val catInvite = checkNotNull(households.inviteCode(home))
        signIn("Ann")
        val annInvite = checkNotNull(households.inviteCode(home))
        softDelete(home)
        signIn("Bob")
        names.save(HouseholdNameCopy(home, "Home"))
        return Seeded(home, ann, bob, cat, setOf(bobOpen, bobExpired), setOf(catInvite, annInvite))
    }

    /** The invites left under the tombstone, as its owner lists them (a get of one is the owner's only), Bob again. */
    private suspend fun HouseholdsEmulatorFixture.left(home: String): Set<String> {
        signIn("Ann")
        return invitesOf(home).also { signIn("Bob") }
    }

    private class Seeded(
        val home: String,
        val ann: String,
        val bob: String,
        val cat: String,
        val bobs: Set<String>,
        val others: Set<String>,
    )

    @Test
    fun aPlainMembersStartDeletesTheirOpenAndExpiredInvitesThenTheMemberDocThenClears() =
        fixture {
            val s = tombstoneWithInvites()
            val order = mutableListOf<String>()
            val notices = SelfHealNotices(Recording(start, order), names, on.appScope)
            assertEquals(HouseholdNotice.HouseholdDeleted("Home"), notices.pending().first())
            assertEquals(s.bobs + s.others, left(s.home)) // nothing written before the notice was seen
            notices.acknowledge()

            assertEquals(listOf("invites", "member"), order.filter { it == "invites" || it == "member" })
            assertEquals(s.others, left(s.home)) // another member's and the owner's invites stay
            assertEquals(listOf(null), fields("users/${s.bob}", "householdId"))
            assertNull(names.copy())
        }

    @Test
    fun aCrashBetweenTheInviteDeletesAndTheMemberDocDeleteIsFinishedByTheNextStart() =
        fixture {
            val s = tombstoneWithInvites()
            val crashed = SelfHealNotices(EndsBeforeTheMemberDelete(start), names, on.appScope)
            crashed.pending().first()
            crashed.acknowledge()
            assertEquals(s.others, left(s.home))
            assertTrue(read("households/${s.home}/members/${s.bob}").exists())
            assertEquals(listOf(s.home), fields("users/${s.bob}", "householdId")) // kept for the next start
            assertEquals(HouseholdNameCopy(s.home, "Home"), names.copy())

            val next = SelfHealNotices(start, names, on.appScope)
            assertEquals(HouseholdNotice.HouseholdDeleted("Home"), next.pending().first())
            next.acknowledge()
            assertFalse(read("households/${s.home}/members/${s.bob}").exists())
            assertEquals(listOf(null), fields("users/${s.bob}", "householdId"))
        }

    @Test
    fun aStartWithTheMemberDocAlreadyGoneStillDeletesTheInvitesBeforeTheClear() =
        fixture {
            val s = tombstoneWithInvites()
            assertTrue(start.deleteOwnMember(s.bob, s.home)) // an earlier P6 delete whose clear failed
            assertEquals(s.bobs + s.others, left(s.home))
            val notices = SelfHealNotices(start, names, on.appScope)
            assertEquals(HouseholdNotice.HouseholdDeleted("Home"), notices.pending().first())
            notices.acknowledge()

            assertEquals(s.others, left(s.home))
            assertEquals(listOf(null), fields("users/${s.bob}", "householdId"))
        }

    @Test
    fun theInviteDeleteAsksTheServerForTheCallersOwnInvitesOnly() =
        fixture {
            val s = tombstoneWithInvites()
            assertFalse(start.deleteOwnInvites(s.cat, s.home)) // the uid guard: another uid writes nothing
            assertTrue(start.deleteOwnInvites(s.bob, s.home))
            assertTrue(start.deleteOwnInvites(s.bob, s.home)) // nothing left: still done
            assertEquals(s.others, left(s.home))
        }

    /** [start] that notes the order of the own-invite and own-member deletes. */
    private class Recording(
        private val start: HouseholdStart,
        private val order: MutableList<String>,
    ) : HouseholdStart by start {
        override suspend fun deleteOwnInvites(
            uid: String,
            householdId: String,
        ) = start.deleteOwnInvites(uid, householdId).also { order += "invites" }

        override suspend fun deleteOwnMember(
            uid: String,
            householdId: String,
        ) = start.deleteOwnMember(uid, householdId).also { order += "member" }
    }

    /** [start] in a process that ends after the invite deletes. */
    private class EndsBeforeTheMemberDelete(
        private val start: HouseholdStart,
    ) : HouseholdStart by start {
        override suspend fun deleteOwnMember(
            uid: String,
            householdId: String,
        ) = false
    }
}
