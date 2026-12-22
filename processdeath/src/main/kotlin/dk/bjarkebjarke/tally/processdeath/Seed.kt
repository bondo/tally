package dk.bjarkebjarke.tally.processdeath

import dk.bjarkebjarke.tally.testing.android.EmulatorAccounts
import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import org.json.JSONArray
import org.json.JSONObject
import java.util.Date
import java.util.UUID

/** A user seeded through the emulators' REST APIs: verified, named, in a Live household (what the home needs). */
class SeededOwner(
    val uid: String,
    val email: String,
    val password: String,
)

/**
 * M2-65: what the tests start from and what they read back, through the Auth and Firestore emulators' REST APIs
 * (project demo-tally), as an administrator past the rules, as M2-43's seeding does. The calls are M2-50's shared ones.
 */
object Seed {
    private const val SCHEMA_VERSION = 1

    fun owner(): SeededOwner {
        val tag = UUID.randomUUID().toString().take(8)
        val email = "owner-$tag@example.test"
        val password = "pw-${UUID.randomUUID()}".take(16)
        val uid = EmulatorAccounts.signUpVerified(email, password)
        val household = "hh$tag"
        EmulatorRest.seedFields("users/$uid", mapOf("householdId" to household, "name" to "Owner"))
        EmulatorRest.seedFields(
            "households/$household",
            mapOf(
                "name" to "Survival home",
                "ownerUid" to uid,
                "createdBy" to uid,
                "createdAt" to Date(0),
                "deleted" to false,
            ),
        )
        EmulatorRest.seedFields(
            "households/$household/members/$uid",
            mapOf("role" to "owner", "displayName" to "Owner", "joinedAt" to Date(0)),
        )
        return SeededOwner(uid, email, password)
    }

    /** A list of [kind] ("PLAIN" or "COLLECTION") owned by [owner]; its id. */
    fun list(
        owner: SeededOwner,
        kind: String,
        name: String,
    ): String {
        val id = "seed${UUID.randomUUID().toString().take(8)}"
        EmulatorRest.seedFields(
            "lists/$id",
            mapOf(
                "kind" to kind,
                "name" to name,
                "createdBy" to owner.uid,
                "sharedWith" to null,
                "schemaVersion" to SCHEMA_VERSION,
                "createdAt" to Date(0),
                "updatedAt" to Date(0),
                "itemCount" to 1,
                "haveCount" to 0,
            ),
        )
        return id
    }

    fun item(
        owner: SeededOwner,
        listId: String,
        name: String,
        releaseYear: Int?,
        reReleaseYear: Int?,
    ): String {
        val id = "item${UUID.randomUUID().toString().take(8)}"
        val years =
            listOfNotNull(releaseYear?.let { "releaseYear" to it }, reReleaseYear?.let { "reReleaseYear" to it })
        EmulatorRest.seedFields(
            "lists/$listId/items/$id",
            mapOf(
                "name" to name,
                "have" to false,
                "createdBy" to owner.uid,
                "createdAt" to Date(0),
            ) + years,
        )
        return id
    }

    /** The ids of the lists [owner] created, all of them (a query, not a page of the whole collection). */
    fun listIds(owner: SeededOwner): Set<String> {
        val filter =
            JSONObject()
                .put("field", JSONObject().put("fieldPath", "createdBy"))
                .put("op", "EQUAL")
                .put("value", JSONObject().put("stringValue", owner.uid))
        val query =
            JSONObject()
                .put("from", JSONArray().put(JSONObject().put("collectionId", "lists")))
                .put("where", JSONObject().put("fieldFilter", filter))
        val rows = EmulatorAdminReads.query(query)
        return (0 until rows.length())
            .mapNotNull { rows.getJSONObject(it).optJSONObject("document")?.getString("name") }
            .map { it.substringAfterLast('/') }
            .toSet()
    }

    /** The fields of the document at [path] as an administrator reads them, or null when it is not there. */
    fun fields(path: String): JSONObject? = EmulatorAdminReads.read(path).optJSONObject("fields")

    fun stringOf(
        fields: JSONObject?,
        name: String,
    ): String? = fields?.optJSONObject(name)?.optString("stringValue")

    fun intOf(
        fields: JSONObject?,
        name: String,
    ): Int? = fields?.optJSONObject(name)?.optString("integerValue")?.toIntOrNull()
}
