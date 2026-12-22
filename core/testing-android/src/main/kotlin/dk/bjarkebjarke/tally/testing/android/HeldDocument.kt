package dk.bjarkebjarke.tally.testing.android

import org.json.JSONArray
import org.json.JSONObject
import java.net.URL

/**
 * M2-142: holds the document at [path] (`collection/id`) on the Firestore emulator until [close]: a REST transaction
 * reads it, as an administrator, so the server keeps another client's write to it waiting while its queries still
 * answer. So a write of the phone under test stays queued for as long as the test needs it, with the phone online.
 */
class HeldDocument(
    path: String,
) : AutoCloseable {
    private val transaction =
        JSONObject(call("beginTransaction", JSONObject(), "Beginning a transaction")).getString("transaction")

    init {
        val read =
            JSONObject()
                .put("documents", JSONArray().put(EmulatorRest.document(path)))
                .put("transaction", transaction)
        call("batchGet", read, "Holding $path")
    }

    /** Ends the transaction with no write: the writes waiting for the document go on. */
    override fun close() {
        call("rollback", JSONObject().put("transaction", transaction), "Releasing a held document")
    }

    private fun call(
        method: String,
        body: JSONObject,
        what: String,
    ) = EmulatorRest.send(
        "POST",
        URL("http://${EmulatorRest.HOST}:${EmulatorRest.FIRESTORE_PORT}/v1/${EmulatorRest.DOCUMENTS}:$method"),
        body,
        what,
        EmulatorRest.Caller("Firestore", EmulatorRest.ADMIN),
    )
}
