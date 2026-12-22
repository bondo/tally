package dk.bjarkebjarke.tally.testing.android

import org.json.JSONArray
import org.json.JSONObject
import java.net.URL

/**
 * Reads of the Firestore emulator past the rules and past the app's Firestore (`Authorization: Bearer owner`), for a
 * test that checks what a pass left behind (#1009): no rules swap, and not the instance the pass ran on.
 */
object EmulatorAdminReads {
    private const val LIST_PAGE_SIZE = 300
    private const val ROOT =
        "http://${EmulatorRest.HOST}:${EmulatorRest.FIRESTORE_PORT}/v1/${EmulatorRest.DOCUMENTS}"

    /** Whether the document at [path] (`collection/id`) is on the server. */
    fun exists(
        path: String,
        port: Int = EmulatorRest.FIRESTORE_PORT,
    ): Boolean =
        EmulatorRest
            .send(
                "GET",
                URL("http://${EmulatorRest.HOST}:$port/v1/${EmulatorRest.DOCUMENTS}/$path"),
                null,
                "Reading $path as an administrator",
                EmulatorRest.Caller("Firestore", EmulatorRest.ADMIN, notFoundIsEmpty = true),
            ).isNotEmpty()

    fun read(
        path: String,
        missingIsEmpty: Boolean = true,
    ): JSONObject = error("M2-120.3: not written, $path $missingIsEmpty")

    fun query(structuredQuery: JSONObject): JSONArray = error("M2-120.3: not written, $structuredQuery")

    fun documents(path: String): List<JSONObject> = error("M2-120.3: not written, $path")

    internal fun <T> everyPage(page: (token: String) -> Pair<List<T>, String>): List<T> =
        error("M2-120.3: not written, $page")

    internal fun pagePath(
        path: String,
        token: String,
    ): String = error("M2-120.3: not written, $path $token")

    /** The ids of the (up to [LIST_PAGE_SIZE]) documents of the collection at [path]. */
    fun ids(path: String): List<String> {
        val body =
            EmulatorRest.send(
                "GET",
                URL("$ROOT/$path?pageSize=$LIST_PAGE_SIZE"),
                null,
                "Listing $path as an administrator",
                EmulatorRest.Caller("Firestore", EmulatorRest.ADMIN),
            )
        val documents = JSONObject(body).optJSONArray("documents") ?: return emptyList()
        return List(documents.length()) { documents.getJSONObject(it).getString("name").substringAfterLast('/') }
    }

    /** The string field [field] of the document at [path] (`collection/id`), or null when either is missing. */
    fun stringField(
        path: String,
        field: String,
    ): String? =
        EmulatorRest
            .send(
                "GET",
                URL("$ROOT/$path"),
                null,
                "Reading $path as an administrator",
                EmulatorRest.Caller("Firestore", EmulatorRest.ADMIN, notFoundIsEmpty = true),
            ).let { RestFields.string(it, field) }
}
