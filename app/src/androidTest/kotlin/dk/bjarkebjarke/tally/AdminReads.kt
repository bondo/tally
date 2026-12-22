package dk.bjarkebjarke.tally

import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** M2-57: what the Firestore emulator holds, read as an administrator past the rules (F12: the server's side). */
object AdminReads {
    /** The REST read of [path]; an empty object for a path with no document. */
    fun get(path: String): JSONObject {
        val url = URL("http://${EmulatorRest.HOST}:${EmulatorRest.FIRESTORE_PORT}/v1/" + EmulatorRest.document(path))
        val connection = url.openConnection() as HttpURLConnection
        connection.connectTimeout = CONNECT_MS
        connection.readTimeout = READ_MS
        try {
            connection.setRequestProperty("Authorization", "Bearer owner")
            if (connection.responseCode == HttpURLConnection.HTTP_NOT_FOUND) return JSONObject()
            return JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Every document under [path], a collection. The emulator answers in pages of at most 150 documents, whatever
     * size is asked for, so each next page is followed (M2-125, #1228).
     */
    fun documents(path: String): List<JSONObject> {
        val all = mutableListOf<JSONObject>()
        var token = ""
        do {
            val after = if (token.isEmpty()) "" else "&pageToken=" + URLEncoder.encode(token, "UTF-8")
            val page = get("$path?pageSize=1000$after")
            val documents = page.optJSONArray("documents")
            for (i in 0 until (documents?.length() ?: 0)) all += documents!!.getJSONObject(i)
            token = page.optString("nextPageToken")
        } while (token.isNotEmpty())
        return all
    }

    /** The ids of the documents under [path], a collection. */
    fun ids(path: String): List<String> = documents(path).map { it.id() }

    /** The id of the one list named [name] (any list a test made), or null. */
    fun listId(name: String): String? =
        documents("lists")
            .firstOrNull {
                val fields = it.optJSONObject("fields")
                fields?.optJSONObject("name")?.optString("stringValue") == name &&
                    fields.optJSONObject("deleting")?.optBoolean("booleanValue") != true
            }?.id()

    private fun JSONObject.id() = getString("name").substringAfterLast('/')

    /** A string, integer or boolean field of the document at [path] as text; "null" for a null; null when absent. */
    fun field(
        path: String,
        name: String,
    ): String? {
        val value = get(path).optJSONObject("fields")?.optJSONObject(name) ?: return null
        val key = value.keys().next()
        return if (key == "nullValue") "null" else value.get(key).toString()
    }

    private const val CONNECT_MS = 2_000
    private const val READ_MS = 20_000
}
