package dk.bjarkebjarke.tally.testing.android

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL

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
    internal const val ADMIN = "Bearer owner"
    private const val RULES_FILE = "firestore.rules"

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

    /** Which emulator a call goes to, for the message when it is not reachable, and the admin token if any. */
    internal class Target(
        val service: String,
        val authorization: String? = null,
    )

    /** Replaces the Firestore emulator's rules with [rules] (the text of a `firestore.rules` file). */
    fun putRules(rules: String) =
        send(
            "PUT",
            URL("http://$HOST:$FIRESTORE_PORT/emulator/v1/projects/$PROJECT_ID:securityRules"),
            JSONObject().put(
                "rules",
                JSONObject().put("files", JSONArray().put(JSONObject().put("name", RULES_FILE).put("content", rules))),
            ),
            "Loading rules",
            Target("Firestore"),
        )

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
            Target("Firestore", ADMIN),
        )
    }

    /** Answers the response body. A refused connection fails naming the [Target]'s service, as [requireReachable]. */
    internal fun send(
        method: String,
        url: URL,
        body: JSONObject?,
        what: String,
        target: Target = Target("Auth"),
    ): String {
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.requestMethod = method
            connection.setRequestProperty("Content-Type", "application/json")
            target.authorization?.let { connection.setRequestProperty("Authorization", it) }
            try {
                if (body != null) {
                    connection.doOutput = true
                    connection.outputStream.use { it.write(body.toString().toByteArray()) }
                }
                check(connection.responseCode == HttpURLConnection.HTTP_OK) {
                    "$what failed: HTTP ${connection.responseCode}"
                }
            } catch (e: java.net.ConnectException) {
                requireReachable(url.host, url.port, target.service)
                throw e
            }
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
