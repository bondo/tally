package dk.bjarkebjarke.tally.data.shape

import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import dk.bjarkebjarke.tally.domain.household.Invites
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test
import java.time.Instant

// trace: M2-76.1
class PayloadsTest {
    private val now = Sentinel.ServerTimestamp

    @Test
    fun `the users doc payloads`() {
        UserPayloads.userName("Ann") shouldBe mapOf("name" to "Ann")
        UserPayloads.newUser("Ann") shouldBe mapOf("householdId" to null, "name" to "Ann")
        UserPayloads.userHousehold("h") shouldBe mapOf("householdId" to "h")
        UserPayloads.userHousehold(null) shouldBe mapOf("householdId" to null)
        UserPayloads.memberName("Ann") shouldBe mapOf("displayName" to "Ann")
    }

    @Test
    fun `the household and member payloads`() {
        HouseholdPayloads.household("u", "Home") shouldBe
            mapOf("createdBy" to "u", "createdAt" to now, "ownerUid" to "u", "deleted" to false, "name" to "Home")
        HouseholdPayloads.ownerMember("Ann") shouldBe
            mapOf("role" to "owner", "displayName" to "Ann", "joinedAt" to now)
        HouseholdPayloads.joinMember("Bo", "code") shouldBe
            mapOf("role" to "member", "displayName" to "Bo", "joinedAt" to now, "viaInvite" to "code")
        HouseholdPayloads.removedMarker() shouldBe mapOf("removedAt" to now)
        HouseholdPayloads.ownerUid("u") shouldBe mapOf("ownerUid" to "u")
        HouseholdPayloads.role("owner") shouldBe mapOf("role" to "owner")
        HouseholdPayloads.tombstone() shouldBe mapOf("deleted" to true, "name" to "", "createdBy" to null)
    }

    @Test
    fun `an invite and the two shapes of its count`() {
        val at = Instant.ofEpochSecond(5)
        HouseholdPayloads.invite("h", "u", at, null) shouldBe
            mapOf(
                "householdId" to "h",
                "createdBy" to "u",
                "expiresAt" to at,
                "createdAt" to now,
                "householdName" to null,
            )
        val hash = Invites.countedInvite("c")
        HouseholdPayloads.inviteCount("c", true) shouldBe
            mapOf("inviteWindow" to now, "invitesInWindow" to 1, "countedInvite" to hash)
        HouseholdPayloads.inviteCount("c", false) shouldBe
            mapOf("invitesInWindow" to Sentinel.Increment(1), "countedInvite" to hash)
    }

    @Test
    fun `toFirestore turns each sentinel and an instant into the SDK's value and leaves data alone`() {
        val sent =
            mapOf(
                "a" to now,
                "b" to Sentinel.Increment(2),
                "c" to Sentinel.Delete,
                "d" to Instant.ofEpochSecond(7, 9),
                "e" to "x",
                "f" to null,
            ).toFirestore()
        sent["a"].shouldBeInstanceOf<FieldValue>()
        sent["b"].shouldBeInstanceOf<FieldValue>()
        sent["c"].shouldBeInstanceOf<FieldValue>()
        sent["d"] shouldBe Timestamp(7, 9)
        sent["e"] shouldBe "x"
        sent["f"] shouldBe null
        (sent["a"] == sent["b"]) shouldBe false
    }
}
