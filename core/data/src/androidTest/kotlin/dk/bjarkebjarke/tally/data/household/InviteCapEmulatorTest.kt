package dk.bjarkebjarke.tally.data.household

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.domain.household.InviteResult
import dk.bjarkebjarke.tally.domain.household.Invites
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.security.SecureRandom
import java.util.Date

/**
 * M2-15 against the Auth and Firestore emulators (`ui` job) with the project's rules: the invite cap (PLAN 3.1 Create
 * invite) over [FirestoreHouseholds], each invite counted in the household's window in its own batch, with the users
 * and helpers of [HouseholdsEmulatorFixture]. Since M2-15.1 the rules admit an invite only with the count
 * whose `countedInvite` is `hashing.sha256(code).toHexString()`, so each created invite proves the app's
 * [Invites.countedInvite] against the rules. The rules' own allow and deny cases are in `firebase/test`.
 */
@RunWith(AndroidJUnit4::class)
class InviteCapEmulatorTest {
    private val on = HouseholdsEmulatorFixture()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    private fun fixture(block: suspend HouseholdsEmulatorFixture.() -> Unit) = on.emulatorTest { on.block() }

    // trace: M2-76
    @Test
    fun twentyInvitesFillTheWindowTheTwentyFirstIsRefusedAndANewWindowOpensOnceItHasEnded() =
        fixture {
            signIn("Ann")
            val home = member(households.create("Home"))
            val codes = List(Invites.CAP) { checkNotNull(households.inviteCode(home)) }
            assertEquals(listOf(Invites.CAP.toLong(), Invites.countedInvite(codes.last())), window(home))

            val windowStart = checkNotNull(read("households/$home").getTimestamp("inviteWindow")).toDate().time
            // +1 to 21, then a new window inside the live one: both denied; the household doc shows the cap
            assertEquals(InviteResult.LimitReached(windowStart + Invites.WINDOW_MS), households.createInvite(home))
            assertEquals(codes.toSet(), invitesOf(home)) // nothing written

            moveInviteWindow(home)
            val next = checkNotNull(households.inviteCode(home))
            assertEquals(listOf(1L, Invites.countedInvite(next)), window(home))
        }

    // trace: M2-76
    @Test
    fun aWrongGuessOfTheWindowIsTriedOnceMoreWithTheOtherShape() =
        fixture {
            signIn("Ann")
            val home = member(households.create("Home"))
            checkNotNull(households.inviteCode(home)) // opens the window
            moveInviteWindow(home) // a window of one invite, ended
            checkNotNull(households.inviteCode(home)) // a new window: its count is 1 again, an unchanged key
            assertEquals(1L, window(home)[0])
            val now = System.currentTimeMillis()

            moveInviteWindow(home, now - Invites.WINDOW_MS + SKEW_MS) // live for SKEW_MS more
            val ahead = FirestoreHouseholds(session, auth, names) { System.currentTimeMillis() + 2 * SKEW_MS }
            val plusOne = checkNotNull(ahead.inviteCode(home)) // a new window guessed, denied, then +1
            assertEquals(listOf(2L, Invites.countedInvite(plusOne)), window(home))

            moveInviteWindow(home, now - Invites.WINDOW_MS - SKEW_MS) // ended SKEW_MS ago
            val behind = FirestoreHouseholds(session, auth, names) { System.currentTimeMillis() - 2 * SKEW_MS }
            val opened = checkNotNull(behind.inviteCode(home)) // +1 guessed, denied, then a new window
            assertEquals(listOf(1L, Invites.countedInvite(opened)), window(home))
        }

    // trace: M2-378 HH-02.4
    @Test
    fun anInviteTheRulesRefuseWithoutTheLimitBeingTheReasonIsRefused() =
        fixture {
            signIn("Ann")
            val home = member(households.create("Home"))
            // past the 1-hour expiry margin: the invite would expire more than the 7 days the rules take from now
            val ahead = FirestoreHouseholds(session, auth, names) { System.currentTimeMillis() + 4 * SKEW_MS }
            assertEquals(InviteResult.Refused, ahead.createInvite(home))
            assertEquals(emptySet<String>(), invitesOf(home))
        }

    @Test
    fun theWireSaysWhetherTheServerHoldsAnInviteWhichIsHowALostAnswerIsTold() =
        fixture {
            signIn("Ann")
            val home = member(households.create("Home"))
            val made = checkNotNull(households.inviteCode(home))
            val wire = FirestoreInviteWire(session)
            assertEquals(true, wire.written(made))
            val never = Invites.newCode(home, SecureRandom())
            assertEquals(false, wire.written(never))
            // a batch the rules refuse is a denial, not a failure that may have been written
            assertEquals(Committed.Denied, wire.commit(home, never, emptyMap(), true))
            assertEquals(false, wire.written(never))
        }

    private suspend fun HouseholdsEmulatorFixture.window(householdId: String) =
        read("households/$householdId").let { listOf(it.getLong("invitesInWindow"), it.getString("countedInvite")) }

    private companion object {
        /** Well inside the 1-hour expiry margin of [Invites.LIFETIME_MS], and above any skew of the phone's clock. */
        const val SKEW_MS = 20 * 60_000L
    }
}

/** Moves [householdId]'s `inviteWindow` to [atMs] (by default, one that ended long ago) with the rules off. */
internal suspend fun HouseholdsEmulatorFixture.moveInviteWindow(
    householdId: String,
    atMs: Long = 0L,
) {
    val household = session.firestore().document("households/$householdId")
    FirebaseEmulator.loadAllowAllRules()
    try {
        household.update("inviteWindow", Timestamp(Date(atMs))).await()
    } finally {
        FirebaseEmulator.restoreProjectRules()
    }
}
