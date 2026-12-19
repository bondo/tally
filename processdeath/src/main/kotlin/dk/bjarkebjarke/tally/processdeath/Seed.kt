package dk.bjarkebjarke.tally.processdeath

import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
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
 * (project demo-tally, reached as 10.0.2.2): admin access (`Bearer owner`) skips the rules, as M2-43's seeding does.
 */
object Seed {
    private const val ADMIN = "Bearer owner"
    private const val SCHEMA_VERSION = 1
    private const val TIMEOUT_MS = 20_000
    private val base = "http://${EmulatorRest.HOST}:${EmulatorRest.AUTH_PORT}/identitytoolkit.googleapis.com/v1"
    private val docs = "http://${EmulatorRest.HOST}:${EmulatorRest.FIRESTORE_PORT}/v1"

    fun owner(): SeededOwner {
        val tag = UUID.randomUUID().toString().take(8)
        val email = "owner-$tag@example.test"
        val password = "pw-${UUID.randomUUID()}".take(16)
        val signUp =
            call("POST", "$base/accounts:signUp?key=fake", signUpBody(email, password), null)
        val uid = JSONObject(checkNotNull(signUp) { "sign-up answered nothing" }).getString("localId")
        val verified = JSONObject().put("localId", uid).put("emailVerified", true)
        call("POST", "$base/projects/${EmulatorRest.PROJECT_ID}/accounts:update", verified, ADMIN)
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
        val body = JSONObject().put("structuredQuery", query)
        val url = "$docs/projects/${EmulatorRest.PROJECT_ID}/databases/(default)/documents:runQuery"
        val rows = JSONArray(checkNotNull(call("POST", url, body, ADMIN)) { "the query answered nothing" })
        return (0 until rows.length())
            .mapNotNull { rows.getJSONObject(it).optJSONObject("document")?.getString("name") }
            .map { it.substringAfterLast('/') }
            .toSet()
    }

    /** The fields of the document at [path] as an administrator reads them, or null when it is not there. */
    fun fields(path: String): JSONObject? {
        val answer = call("GET", "$docs/${EmulatorRest.document(path)}", null, ADMIN, notFoundIsEmpty = true)
        return answer?.let { JSONObject(it).optJSONObject("fields") }
    }

    fun stringOf(
        fields: JSONObject?,
        name: String,
    ): String? = fields?.optJSONObject(name)?.optString("stringValue")

    fun intOf(
        fields: JSONObject?,
        name: String,
    ): Int? = fields?.optJSONObject(name)?.optString("integerValue")?.toIntOrNull()

    private fun signUpBody(
        email: String,
        password: String,
    ) = JSONObject().put("email", email).put("password", password).put("returnSecureToken", true)

    private fun call(
        method: String,
        url: String,
        body: JSONObject?,
        authorization: String?,
        notFoundIsEmpty: Boolean = false,
    ): String? {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.requestMethod = method
            connection.setRequestProperty("Content-Type", "application/json")
            authorization?.let { connection.setRequestProperty("Authorization", it) }
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            if (notFoundIsEmpty && connection.responseCode == HttpURLConnection.HTTP_NOT_FOUND) return null
            check(
                connection.responseCode == HttpURLConnection.HTTP_OK,
            ) { "$method $url failed: HTTP ${connection.responseCode}" }
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
