package dk.bjarkebjarke.tally.data.household

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.data.list.FirestoreLists
import dk.bjarkebjarke.tally.domain.household.HouseholdNameCopy
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.household.SelfHealNotices
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import dk.bjarkebjarke.tally.trace.AndroidSectionTracer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-156 HH-06.1

/**
 * M2-156 (#1240) against the Auth and Firestore emulators (`ui` job) with the project's rules: Bob's removal notice is
 * open on two devices, two [SelfHealNotices] with their own name copies; OK on the second reads the membership again.
 */
@RunWith(AndroidJUnit4::class)
class StaleNoticeEmulatorTest {
    private val on = HouseholdsEmulatorFixture()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }

    /** The second device's name copy; the first device's is the fixture's. */
    private val tabletNames = HouseholdsEmulatorFixture.MemoryNameStore()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    @Test
    fun okOnASecondDeviceAfterARejoinOnTheFirstLeavesTheHouseholdAndTheSharedListAsTheyAre() =
        fixture {
            val removed = removedBob()
            val (phone, tablet) = noticeOnBoth(removed)
            phone.acknowledge()
            assertEquals(listOf(null), sharedWith(removed)) // the removal's cleanup
            assertEquals(Membership.Member(removed.home), households.join(removed.nextInvite))
            assertEquals(ListSharing.Done, lists.share(removed.list))

            tablet.acknowledge()
            assertEquals(listOf(removed.home), sharedWith(removed)) // still shared
            assertEquals(listOf(removed.home), fields("users/${removed.bob}", "householdId"))
            assertTrue(read("households/${removed.home}/members/${removed.bob}").exists())
            assertEquals(HouseholdNameCopy(removed.home, "Home"), tabletNames.copy())
            assertNull(tablet.pending().first())
        }

    @Test
    fun okOnBothDevicesWithoutARejoinLeavesTheCleanupDoneAndBothNoticesEnded() =
        fixture {
            val removed = removedBob()
            val (phone, tablet) = noticeOnBoth(removed)
            tablet.acknowledge()
            phone.acknowledge()
            assertEquals(listOf(null), sharedWith(removed))
            assertEquals(listOf(null), fields("users/${removed.bob}", "householdId"))
            assertNull(tabletNames.copy())
            assertNull(names.copy())
            assertNull(phone.pending().first())
            assertNull(tablet.pending().first())
        }

    private fun fixture(block: suspend HouseholdsEmulatorFixture.() -> Unit) = on.emulatorTest { on.block() }

    private class Removed(
        val home: String,
        val bob: String,
        val list: String,
        val nextInvite: String,
    )

    /** Bob, signed in: removed from Ann's household, his list still shared, one more invite of hers left to join by. */
    private suspend fun HouseholdsEmulatorFixture.removedBob(): Removed {
        signIn("Ann")
        val home = member(households.create("Home"))
        val (toBob, nextInvite) = List(2) { checkNotNull(households.inviteCode(home)) }
        val bob = signIn("Bob")
        assertEquals(Membership.Member(home), households.join(toBob))
        val list = (lists.create(ListKind.PLAIN, "Bob's") as ListCreation.Created).id
        session.firestore().waitForPendingWrites().await()
        assertEquals(ListSharing.Done, lists.share(list))
        signIn("Ann")
        removeMember(home, bob)
        signIn("Bob")
        return Removed(home, bob, list, nextInvite)
    }

    /** The notice raised on the phone and on the tablet, not yet seen on either. */
    private suspend fun HouseholdsEmulatorFixture.noticeOnBoth(
        removed: Removed,
    ): Pair<SelfHealNotices, SelfHealNotices> {
        val tabletStart = FirestoreHouseholdStart(session, auth, tabletNames, AndroidSectionTracer)
        names.save(HouseholdNameCopy(removed.home, "Home"))
        tabletNames.save(HouseholdNameCopy(removed.home, "Home"))
        val both = SelfHealNotices(start, names, appScope) to SelfHealNotices(tabletStart, tabletNames, appScope)
        for (notices in both.toList()) assertEquals(HouseholdNotice.Removed("Home"), notices.pending().first())
        return both
    }

    /** The `sharedWith` of Bob's list, read from the server. */
    private suspend fun HouseholdsEmulatorFixture.sharedWith(removed: Removed) =
        fields("lists/${removed.list}", "sharedWith")
}
