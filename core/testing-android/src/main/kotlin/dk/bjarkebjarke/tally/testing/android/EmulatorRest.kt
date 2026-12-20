package dk.bjarkebjarke.tally.testing.android

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * M2-50: the REST calls of the Firebase emulators of the `ui` job (`firebase emulators:exec --only auth,firestore`,
 * project `demo-tally`) on the host, which an Android emulator reaches as 10.0.2.2. No Android Context and no Firebase
 * SDK here: :core:data's `FirebaseEmulator` keeps the FirebaseApp half, and :app's tests use these calls as they are.
 */
object EmulatorRest {
    const val HOST = "10.0.2.2"
    const val AUTH_PORT = 9099
    const val FIRESTORE_PORT = 8080
    const val PROJECT_ID = "demo-tally"
    private const val CONNECT_TIMEOUT_MS = 2_000
    private const val READ_TIMEOUT_MS = 20_000
    internal const val ADMIN = "Bearer owner"
    internal const val CLIENT_CLOSED_ATTEMPTS = 3
    private const val CLIENT_CLOSED = 499
    private const val RULES_FILE = "firestore.rules"
    internal const val DOCUMENTS = "projects/$PROJECT_ID/databases/(default)/documents"

    /** Fails the test, naming the service, when nothing listens at [host]:[port]: the emulators are not running. */
    fun requireReachable(
        host: String,
        port: Int,
        service: String,
    ) {
        try {
            Socket().use { it.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS) }
        } catch (e: IOException) {
            throw AssertionError(
                "The $service emulator is not reachable at $host:$port. Run the tests in `firebase emulators:exec`.",
                e,
            )
        }
    }

    fun requireRunning() {
        requireReachable(HOST, AUTH_PORT, "Auth")
        requireReachable(HOST, FIRESTORE_PORT, "Firestore")
    }

    /** Replaces the Firestore emulator's rules with [rules] (the text of a `firestore.rules` file). */
    fun putRules(
        rules: String,
        port: Int = FIRESTORE_PORT,
    ) = send(
        "PUT",
        URL("http://$HOST:$port/emulator/v1/projects/$PROJECT_ID:securityRules"),
        JSONObject().put(
            "rules",
            JSONObject().put("files", JSONArray().put(JSONObject().put("name", RULES_FILE).put("content", rules))),
        ),
        "Loading rules",
        Caller("Firestore"),
    )

    /**
     * Commits [writes] (REST `Write` objects, each naming its document by [document]) past the rules, as another
     * phone's write while the one under test is offline: the Firestore emulator takes [ADMIN] as admin access.
     * With [idempotent] (every write sets a whole document or a mask the same way when repeated, none is a transform)
     * a 499 is retried, see [send].
     */
    fun commitAsAdmin(
        vararg writes: JSONObject,
        idempotent: Boolean = false,
    ) = send(
        "POST",
        URL("http://$HOST:$FIRESTORE_PORT/v1/$DOCUMENTS:commit"),
        JSONObject().put("writes", JSONArray(writes.toList())),
        "Committing as an administrator",
        Caller("Firestore", ADMIN, retryClientClosed = idempotent),
    )

    /** The REST name of the document at [path]. */
    fun document(path: String) = "$DOCUMENTS/$path"

    /**
     * Writes the document at [path] (`collection/id`) with string [fields], as an administrator: the Firestore
     * emulator takes the token `owner` as admin access and skips the rules. For seeding what a test starts from.
     */
    fun seedDocument(
        path: String,
        fields: Map<String, String>,
        port: Int = FIRESTORE_PORT,
    ) {
        val values = JSONObject()
        fields.forEach { (name, value) -> values.put(name, JSONObject().put("stringValue", value)) }
        send(
            "PATCH",
            URL("http://$HOST:$port/v1/projects/$PROJECT_ID/databases/(default)/documents/$path"),
            JSONObject().put("fields", values),
            "Seeding $path",
            Caller("Firestore", ADMIN, retryClientClosed = true),
        )
    }

    /**
     * As [seedDocument], with typed [fields]: a String, Boolean, Long or Int, a [Date] (a timestamp) or null. Any other
     * type fails the test, so a seeded shape never holds a value this helper guessed at.
     */
    fun seedFields(
        path: String,
        fields: Map<String, Any?>,
        port: Int = FIRESTORE_PORT,
    ) {
        val values = JSONObject()
        fields.forEach { (name, value) -> values.put(name, typed(value)) }
        send(
            "PATCH",
            URL("http://$HOST:$port/v1/projects/$PROJECT_ID/databases/(default)/documents/$path"),
            JSONObject().put("fields", values),
            "Seeding $path",
            Caller("Firestore", ADMIN, retryClientClosed = true),
        )
    }

    private fun typed(value: Any?): JSONObject =
        when (value) {
            null -> JSONObject().put("nullValue", JSONObject.NULL)
            is String -> JSONObject().put("stringValue", value)
            is Boolean -> JSONObject().put("booleanValue", value)
            is Int -> JSONObject().put("integerValue", value.toString())
            is Long -> JSONObject().put("integerValue", value.toString())
            is Date -> JSONObject().put("timestampValue", timestamp(value))
            else -> error("Cannot seed a ${value::class.java.simpleName}")
        }

    private fun timestamp(date: Date): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(date)

    /** Whom a REST call is for: the emulator [service] it names when unreachable, and its `Authorization` header. */
    internal class Caller(
        val service: String,
        val authorization: String? = null,
        val notFoundIsEmpty: Boolean = false,
        val readTimeoutMs: Int = READ_TIMEOUT_MS,
        val retryClientClosed: Boolean = false,
    ) {
        internal companion object {
            /** The caller of [commitAsAdmin]: it retries a 499 only for [idempotent] writes. */
            fun commit(idempotent: Boolean = false) = Caller("Firestore", ADMIN, retryClientClosed = idempotent)

            /** The caller of the seed helpers: a whole-document write, the same when repeated, so a 499 is retried. */
            val SEED = Caller("Firestore", ADMIN)
        }
    }

    /**
     * Answers the response body. A refused connection fails naming [service], as [requireReachable]. With
     * [Caller.retryClientClosed] (for an idempotent write only) an answer of 499, which the Firestore emulator gives
     * when it closed the request itself (#1147), is sent again up to [CLIENT_CLOSED_ATTEMPTS] times in all.
     */
    internal fun send(
        method: String,
        url: URL,
        body: JSONObject?,
        what: String,
        caller: Caller,
    ): String {
        var attempt = 1
        while (true) {
            val answer = sendOnce(method, url, body, what, caller)
            if (answer.code == CLIENT_CLOSED && caller.retryClientClosed &&
                attempt < CLIENT_CLOSED_ATTEMPTS
            ) {
                attempt++
                continue
            }
            check(answer.ok) { "$what failed: HTTP ${answer.code}" }
            return answer.body
        }
    }

    private class Answer(
        val code: Int,
        val body: String,
    ) {
        val ok get() = code == HttpURLConnection.HTTP_OK
    }

    private fun sendOnce(
        method: String,
        url: URL,
        body: JSONObject?,
        what: String,
        caller: Caller,
    ): Answer {
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            // A stalled emulator fails this call, naming it: a blocking call no coroutine timeout can cancel (#1009).
            connection.readTimeout = caller.readTimeoutMs
            connection.requestMethod = method
            connection.setRequestProperty("Content-Type", "application/json")
            caller.authorization?.let { connection.setRequestProperty("Authorization", it) }
            try {
                if (body != null) {
                    connection.doOutput = true
                    connection.outputStream.use { it.write(body.toString().toByteArray()) }
                }
                val code = connection.responseCode
                return when {
                    caller.notFoundIsEmpty && code == HttpURLConnection.HTTP_NOT_FOUND -> {
                        Answer(HttpURLConnection.HTTP_OK, "")
                    }

                    code != HttpURLConnection.HTTP_OK -> {
                        Answer(code, "")
                    }

                    else -> {
                        Answer(code, connection.inputStream.bufferedReader().use { it.readText() })
                    }
                }
            } catch (e: ConnectException) {
                requireReachable(url.host, url.port, caller.service)
                throw e
            } catch (e: SocketTimeoutException) {
                throw AssertionError("$what: no answer from the ${caller.service} emulator: ${e.message}", e)
            }
        } finally {
            connection.disconnect()
        }
    }
}
