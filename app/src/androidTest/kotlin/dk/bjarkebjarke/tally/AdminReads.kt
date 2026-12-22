package dk.bjarkebjarke.tally

import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import org.json.JSONObject

/** M2-57: what the Firestore emulator holds, read as an administrator past the rules (F12: the server's side). */
object AdminReads {
    /** The REST read of [path]; an empty object for a path with no document. */
    fun get(path: String): JSONObject = EmulatorAdminReads.read(path)

    /** Every document under [path], a collection, all its pages (M2-125, #1228). */
    fun documents(path: String): List<JSONObject> = EmulatorAdminReads.documents(path)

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
}
