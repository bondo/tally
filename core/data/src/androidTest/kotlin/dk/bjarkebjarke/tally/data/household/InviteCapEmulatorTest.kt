package dk.bjarkebjarke.tally.data.household

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.domain.household.Invites
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Date

/**
 * M2-15 against the Auth and Firestore emulators (`ui` job) with the project's rules: the invite cap (PLAN 3.1 Create
 * invite) over [FirestoreHouseholds], each invite counted in the household's window in its own batch, with the users
 * and helpers of [HouseholdsEmulatorTest] as the fixture. The rules' own allow and deny cases are in `firebase/test`.
 */
@RunWith(AndroidJUnit4::class)
class InviteCapEmulatorTest {
    private val on = HouseholdsEmulatorTest()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    private fun fixture(block: suspend HouseholdsEmulatorTest.() -> Unit) = on.emulatorTest { on.block() }

    @Test
    fun twentyInvitesFillTheWindowTheTwentyFirstIsRefusedAndANewWindowOpensOnceItHasEnded() =
        fixture {
            signIn("Ann")
            val home = member(households.create("Home"))
            val codes = List(Invites.CAP) { checkNotNull(households.createInvite(home)) }
            assertEquals(listOf(Invites.CAP.toLong(), Invites.countedInvite(codes.last())), window(home))

            assertNull(households.createInvite(home)) // +1 to 21, then a new window inside the live one: both denied
            assertEquals(codes.toSet(), invitesOf(home)) // nothing written

            endInviteWindow(home)
            val next = checkNotNull(households.createInvite(home))
            assertEquals(listOf(1L, Invites.countedInvite(next)), window(home))
            assertEquals(codes.toSet() + next, invitesOf(home))
        }

    @Test
    fun aWrongGuessOfTheWindowIsTriedOnceMoreWithTheOtherShape() =
        fixture {
            signIn("Ann")
            val home = member(households.create("Home"))
            checkNotNull(households.createInvite(home)) // opens the window
            val now = System.currentTimeMillis()

            setInviteWindow(home, now - Invites.WINDOW_MS + SKEW_MS) // live for SKEW_MS more
            val ahead = FirestoreHouseholds(session, auth, names) { System.currentTimeMillis() + 2 * SKEW_MS }
            val plusOne = checkNotNull(ahead.createInvite(home)) // a new window guessed, denied, then +1
            assertEquals(listOf(2L, Invites.countedInvite(plusOne)), window(home))

            setInviteWindow(home, now - Invites.WINDOW_MS - SKEW_MS) // ended SKEW_MS ago
            val behind = FirestoreHouseholds(session, auth, names) { System.currentTimeMillis() - 2 * SKEW_MS }
            val opened = checkNotNull(behind.createInvite(home)) // +1 guessed, denied, then a new window
            assertEquals(listOf(1L, Invites.countedInvite(opened)), window(home))
        }

    private suspend fun HouseholdsEmulatorTest.window(householdId: String) =
        read("households/$householdId").let { listOf(it.getLong("invitesInWindow"), it.getString("countedInvite")) }

    private companion object {
        /** Well inside the 1-hour expiry margin of [Invites.LIFETIME_MS], and above any skew of the phone's clock. */
        const val SKEW_MS = 20 * 60_000L
    }
}

/**
 * Sets [householdId]'s `inviteWindow` to [atMs] as an administrator would (the rules allow no member that), so a
 * test can move a window without waiting a day.
 */
internal suspend fun HouseholdsEmulatorTest.setInviteWindow(
    householdId: String,
    atMs: Long,
) {
    FirebaseEmulator.loadAllowAllRules()
    try {
        session
            .firestore()
            .document("households/$householdId")
            .update("inviteWindow", Timestamp(Date(atMs)))
            .await()
    } finally {
        FirebaseEmulator.restoreProjectRules()
    }
}

/** Ends [householdId]'s invite window, so its next invite opens a new one (PLAN 3.1 Create invite). */
internal suspend fun HouseholdsEmulatorTest.endInviteWindow(householdId: String) = setInviteWindow(householdId, 0L)
