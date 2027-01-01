package dk.bjarkebjarke.tally.data.shape

import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import dk.bjarkebjarke.tally.domain.household.Invites
import dk.bjarkebjarke.tally.domain.list.ItemBatch
import dk.bjarkebjarke.tally.domain.list.ItemChange
import dk.bjarkebjarke.tally.domain.list.ItemField
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemWrite
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test
import java.time.Instant

// trace: M2-76.1
// trace: M2-76.2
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

    // trace: M2-197.1.2
    @Test
    fun `a pin and an unpin change one id of pinned and nothing else`() {
        UserPayloads.pin("l") shouldBe mapOf("pinned" to Sentinel.ArrayUnion("l"))
        UserPayloads.unpin("l") shouldBe mapOf("pinned" to Sentinel.ArrayRemove("l"))
    }

    // trace: M2-199.1.2.1
    @Test
    fun `an archive and a bring back each take the pin off in the same write`() {
        UserPayloads.archive("l") shouldBe
            mapOf("archived" to Sentinel.ArrayUnion("l"), "pinned" to Sentinel.ArrayRemove("l"))
        UserPayloads.unarchive("l") shouldBe
            mapOf("archived" to Sentinel.ArrayRemove("l"), "pinned" to Sentinel.ArrayRemove("l"))
    }

    // trace: M2-197.1.2
    @Test
    fun `toFirestore turns an array union and remove into the SDK's values`() {
        val sent = mapOf("a" to Sentinel.ArrayUnion("l"), "b" to Sentinel.ArrayRemove("l")).toFirestore()
        (sent["a"] as FieldValue).javaClass shouldBe FieldValue.arrayUnion("l").javaClass
        (sent["b"] as FieldValue).javaClass shouldBe FieldValue.arrayRemove("l").javaClass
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
        HouseholdPayloads.handOver("u") shouldBe mapOf("ownerUid" to "u", "createdBy" to null)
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
        sent["a"] shouldBe FieldValue.serverTimestamp()
        sent["b"] shouldBe FieldValue.increment(2)
        sent["b"] shouldNotBe FieldValue.increment(1)
        sent["c"] shouldBe FieldValue.delete()
        sent["d"] shouldBe Timestamp(7, 9)
        sent["e"] shouldBe "x"
        sent["f"] shouldBe null
    }

    @Test
    fun `the list payloads`() {
        ListPayloads.list("Movies", "  Films ", "u", 1) shouldBe
            mapOf(
                "kind" to "Movies",
                "name" to "Films",
                "createdBy" to "u",
                "sharedWith" to null,
                "schemaVersion" to 1,
                "createdAt" to now,
                "updatedAt" to now,
                "itemCount" to 0,
                "haveCount" to 0,
            )
        ListPayloads.listName(" New ") shouldBe mapOf("name" to "New", "updatedAt" to now)
        ListPayloads.sharedWith("h") shouldBe mapOf("sharedWith" to "h", "updatedAt" to now)
        ListPayloads.sharedWith(null) shouldBe mapOf("sharedWith" to null, "updatedAt" to now)
        ListPayloads.sharedFromNow("h") shouldBe
            mapOf("sharedWith" to "h", "updatedAt" to now, "historyFrom" to now, "historyPrivate" to true)
        ListPayloads.deleting() shouldBe mapOf("deleting" to true, "updatedAt" to now)
        ListPayloads.historyCleared() shouldBe mapOf("historyCleared" to true, "updatedAt" to now)
    }

    @Test
    fun `an item with and without years, and the stamp and have payloads`() {
        ItemPayloads.item(NewItem("Dune", false, "u", now, null, null)) shouldBe
            mapOf("name" to "Dune", "have" to false, "createdBy" to "u", "createdAt" to now)
        ItemPayloads.item(NewItem("Dune", true, null, Instant.ofEpochSecond(3), 1965, 1984)) shouldBe
            mapOf(
                "name" to "Dune",
                "have" to true,
                "createdBy" to null,
                "createdAt" to Instant.ofEpochSecond(3),
                "releaseYear" to 1965,
                "reReleaseYear" to 1984,
            )
        ItemPayloads.item(NewItem("Dune", false, "u", now, null, 1984)) shouldBe
            mapOf("name" to "Dune", "have" to false, "createdBy" to "u", "createdAt" to now, "reReleaseYear" to 1984)
        ItemPayloads.stamp("u") shouldBe mapOf("updatedAt" to now, "updatedBy" to "u")
        ItemPayloads.have(true) shouldBe mapOf("have" to true)
        ItemPayloads.have(false) shouldBe mapOf("have" to false)
    }

    @Test
    fun `an anonymise update nulls only the flagged uid fields`() {
        ItemPayloads.anonymised(createdBy = true, updatedBy = false) shouldBe mapOf("createdBy" to null)
        ItemPayloads.anonymised(createdBy = false, updatedBy = true) shouldBe mapOf("updatedBy" to null)
        ItemPayloads.anonymised(createdBy = true, updatedBy = true) shouldBe
            mapOf("createdBy" to null, "updatedBy" to null)
        ItemPayloads.anonymised(createdBy = false, updatedBy = false) shouldBe emptyMap()
    }

    @Test
    fun `an edit writes the changed fields only and a cleared year is removed`() {
        val fields = ItemFields(" Dune ", 1965, null)
        ItemPayloads.edit(listOf(ItemField.Name), fields) shouldBe mapOf("name" to "Dune")
        ItemPayloads.edit(listOf(ItemField.ReleaseYear), fields) shouldBe mapOf("releaseYear" to 1965)
        ItemPayloads.edit(listOf(ItemField.ReReleaseYear), fields) shouldBe mapOf("reReleaseYear" to Sentinel.Delete)
        ItemPayloads.edit(ItemField.entries, fields) shouldBe
            mapOf("name" to "Dune", "releaseYear" to 1965, "reReleaseYear" to Sentinel.Delete)
        ItemPayloads.edit(emptyList(), fields) shouldBe emptyMap()
        ItemField.Name.key shouldBe "name"
        ItemField.ReleaseYear.key shouldBe "releaseYear"
        ItemField.ReReleaseYear.key shouldBe "reReleaseYear"
    }

    @Test
    fun `the list counts of a create, a tick, an untick and a delete batch`() {
        val create = ItemBatch(ItemChange.Create("i", true), ItemWrite.Create, 1, 1)
        ItemPayloads.counts(create, "i") shouldBe
            mapOf(
                "itemCount" to Sentinel.Increment(1),
                "haveCount" to Sentinel.Increment(1),
                "countedItem" to "i",
                "updatedAt" to now,
            )
        val tick = ItemBatch(ItemChange.SetHave("i", true), ItemWrite.Update, 0, 1)
        ItemPayloads.counts(tick, "i") shouldBe
            mapOf("haveCount" to Sentinel.Increment(1), "countedItem" to "i", "updatedAt" to now)
        val untick = ItemBatch(ItemChange.SetHave("i", false), ItemWrite.Update, 0, -1)
        ItemPayloads.counts(untick, "i") shouldBe
            mapOf("haveCount" to Sentinel.Increment(-1), "countedItem" to "i", "updatedAt" to now)
        val delete = ItemBatch(ItemChange.Delete("i"), ItemWrite.Delete, -1, 0)
        ItemPayloads.counts(delete, "i") shouldBe
            mapOf("itemCount" to Sentinel.Increment(-1), "countedItem" to "i", "updatedAt" to now)
    }

    // trace: M2-270.6
    @Test
    fun `the start of My order holds every id in one text, and no place`() {
        val (one, two) = "Vt7KpX3sNy5HdJ1wGe9A" to "2bQfM6zUr8LcS4kTa0EW"
        OrderPayloads.start(listOf(two, one)) shouldBe
            mapOf("start" to two + one, "startedAt" to now, "placed" to emptyMap<String, Any?>())
        OrderPayloads.start(emptyList()) shouldBe
            mapOf("start" to "", "startedAt" to now, "placed" to emptyMap<String, Any?>())
        ListPayloads.sort("HAND") shouldBe mapOf("sort" to "HAND", "updatedAt" to now)
        ListPayloads.sort("KIND") shouldBe mapOf("sort" to "KIND", "updatedAt" to now)
    }

    // trace: M2-270.6
    @Test
    fun `a move names the path of each place it sets or takes out, never the map placed`() {
        OrderPayloads.move(mapOf("a" to "G")) shouldBe mapOf("placed.a" to "G")
        OrderPayloads.move(mapOf("a" to "G", "2b" to "0001")) shouldBe mapOf("placed.a" to "G", "placed.2b" to "0001")
        OrderPayloads.move(mapOf("a" to "G"), takeOut = setOf("b", "c")) shouldBe
            mapOf("placed.a" to "G", "placed.b" to Sentinel.Delete, "placed.c" to Sentinel.Delete)
        OrderPayloads.move(emptyMap(), takeOut = setOf("a")) shouldBe mapOf("placed.a" to Sentinel.Delete)
    }
}
