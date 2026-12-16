package dk.bjarkebjarke.tally.data.household

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.domain.household.HouseholdMember
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M1-48.2 AUTH-12.5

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
            assertEquals(setOf(HouseholdMember(ann, "Ann"), HouseholdMember("named", "Nina")), shown?.toSet())
            assertEquals(false, shown?.any { "@" in it.displayName })
        }
}
