package dk.bjarkebjarke.tally.testing.android

import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.net.URLEncoder

/**
 * Reads of the Firestore emulator past the rules and past the app's Firestore (`Authorization: Bearer owner`), for a
 * test that checks what a pass left behind (#1009): no rules swap, and not the instance the pass ran on.
 */
object EmulatorAdminReads {
    private const val PAGE_SIZE = 1000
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

    /**
     * The REST read of [path], under the database's documents; it may carry a query (`lists?pageSize=10`). A document
     * that is not there reads as an empty object, or fails the test when [missingIsEmpty] is false.
     */
    fun read(
        path: String,
        missingIsEmpty: Boolean = true,
    ): JSONObject {
        val body =
            EmulatorRest.send(
                "GET",
                URL("$ROOT/$path"),
                null,
                "Reading $path as an administrator",
                EmulatorRest.Caller("Firestore", EmulatorRest.ADMIN, notFoundIsEmpty = missingIsEmpty),
            )
        return if (body.isEmpty()) JSONObject() else JSONObject(body)
    }

    /** The answer rows of [structuredQuery] (REST `StructuredQuery`) on the database's top-level collections. */
    fun query(structuredQuery: JSONObject): JSONArray =
        JSONArray(
            EmulatorRest.send(
                "POST",
                URL("$ROOT:runQuery"),
                JSONObject().put("structuredQuery", structuredQuery),
                "Querying as an administrator",
                EmulatorRest.Caller("Firestore", EmulatorRest.ADMIN),
            ),
        )

    /**
     * Every document under [path], a collection. The emulator answers in pages of at most 150 documents, whatever
     * size is asked for, so each next page is followed (M2-125, #1228).
     */
    fun documents(path: String): List<JSONObject> =
        everyPage { token ->
            val page = read(pagePath(path, token))
            val documents = page.optJSONArray("documents")
            List(documents?.length() ?: 0) { documents!!.getJSONObject(it) } to page.optString("nextPageToken")
        }

    /** The ids of the documents under [path], a collection. */
    fun ids(path: String): List<String> = documents(path).map { it.getString("name").substringAfterLast('/') }

    /** The items of all pages: [page] answers those of the page at a token ("" is the first) and the next token. */
    internal fun <T> everyPage(page: (token: String) -> Pair<List<T>, String>): List<T> {
        val all = mutableListOf<T>()
        var token = ""
        do {
            val (items, next) = page(token)
            all += items
            token = next
        } while (token.isNotEmpty())
        return all
    }

    internal fun pagePath(
        path: String,
        token: String,
    ): String {
        val after = if (token.isEmpty()) "" else "&pageToken=" + URLEncoder.encode(token, "UTF-8")
        return "$path?pageSize=$PAGE_SIZE$after"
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
