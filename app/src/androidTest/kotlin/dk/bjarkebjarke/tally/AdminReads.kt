package dk.bjarkebjarke.tally

import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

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

    /** The ids of the documents under [path], a collection. */
    fun ids(path: String): List<String> {
        val documents = get("$path?pageSize=1000").optJSONArray("documents") ?: return emptyList()
        return (0 until documents.length()).map {
            documents.getJSONObject(it).getString("name").substringAfterLast('/')
        }
    }

    /** The id of the one list named [name] (any list a test made), or null. */
    fun listId(name: String): String? =
        ids("lists").firstOrNull { id ->
            val fields = get("lists/$id").optJSONObject("fields")
            fields?.optJSONObject("name")?.optString("stringValue") == name &&
                fields.optJSONObject("deleting")?.optBoolean("booleanValue") != true
        }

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
