package dk.bjarkebjarke.tally.data.household

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.domain.household.HouseholdMember
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Duration
import java.time.Instant

// trace: M1-48.2 AUTH-12.5
// trace: M3-24.4.2

private val CLOCK_SLACK = Duration.ofMinutes(5)

/**
 * M1-48.2 against the Auth and Firestore emulators (`ui` job) with the project's rules: [FirestoreHouseholdDetails]
 * shows a member by the display name alone, and never falls back to an email (AUTH-12.5). The member docs are seeded
 * past the rules (the rules' own refusal of an `email` key is in `firebase/test`), with the fixture of
 * [HouseholdsEmulatorFixture].
 */
@RunWith(AndroidJUnit4::class)
class MemberNamesEmulatorTest {
    private val on = HouseholdsEmulatorFixture()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    private fun fixture(block: suspend HouseholdsEmulatorFixture.() -> Unit) = on.emulatorTest { on.block() }

    @Test
    fun aMemberWithAnEmailKeyShowsByNameAndOneWithAnEmailButNoNameIsDropped() =
        fixture {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val details = FirestoreHouseholdDetails(session, auth, names)

            EmulatorRest.seedDocument(
                "households/$home/members/named",
                mapOf("role" to "member", "displayName" to "Nina", "email" to "nina@example.com"),
            )
            EmulatorRest.seedDocument(
                "households/$home/members/nameless",
                mapOf("role" to "member", "email" to "nameless@example.com"),
            )

            val shown = details.members(home).first { it?.size == 2 }
            assertEquals(
                setOf(HouseholdMember(ann, "Ann"), HouseholdMember("named", "Nina")),
                shown?.map { it.copy(joinedAt = null) }?.toSet(),
            )
            assertEquals(false, shown?.any { "@" in it.displayName })
        }

    /** M3.md H19: the log of changes names a member only from their join on. A doc without the time gives none. */
    @Test
    fun aMemberShowsWithTheServersTimeOfTheirJoin() =
        fixture {
            val ann = signIn("Ann")
            val before = Instant.now().minus(CLOCK_SLACK)
            val home = member(households.create("Home"))
            EmulatorRest.seedDocument(
                "households/$home/members/named",
                mapOf(
                    "role" to "member",
                    "displayName" to "Nina",
                ),
            )

            val shown = FirestoreHouseholdDetails(session, auth, names).members(home).first { it?.size == 2 }
            val joined = checkNotNull(checkNotNull(shown).single { it.uid == ann }.joinedAt)
            assertTrue("joined at $joined", joined > before && joined < Instant.now().plus(CLOCK_SLACK))
            assertNull(checkNotNull(shown).single { it.uid == "named" }.joinedAt)
        }
}
