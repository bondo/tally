package dk.bjarkebjarke.tally.data

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL

/**
 * The Firebase emulators of the `ui` job (`firebase emulators:exec --only auth,firestore`, project `demo-tally`) on the
 * host, which an Android emulator reaches as 10.0.2.2. No Google Services plugin: tests build their own [FirebaseApp].
 */
object FirebaseEmulator {
    const val HOST = "10.0.2.2"
    const val AUTH_PORT = 9099
    const val FIRESTORE_PORT = 8080
    const val PROJECT_ID = "demo-tally"
    private const val API_KEY = "fake-api-key"

    private const val APP_NAME = "emulators"
    private const val UNREACHABLE_APP_NAME = "unreachable"
    private const val UNREACHABLE_PORT = 1
    private const val CONNECT_TIMEOUT_MS = 2_000
    private const val RULES_FILE = "firestore.rules"
    private const val DOCUMENTS = "projects/$PROJECT_ID/databases/(default)/documents"
    private const val ALLOW_ALL_RULES =
        "rules_version = '2'; service cloud.firestore { match /databases/{db}/documents " +
            "{ match /{doc=**} { allow read, write: if true; } } }"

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

    /**
     * The one [FirebaseApp] of the test process, pointed at both emulators. Shared and never deleted: Firebase Auth
     * keeps the first app it saw in a static, so an app deleted after one test breaks Auth in every later test.
     */
    @Synchronized
    fun app(context: Context): FirebaseApp {
        val existing = FirebaseApp.getApps(context).firstOrNull { it.name == APP_NAME }
        if (existing != null) return existing
        val app =
            FirebaseApp.initializeApp(
                context,
                FirebaseOptions
                    .Builder()
                    .setProjectId(PROJECT_ID)
                    .setApplicationId("1:1:android:0")
                    .setApiKey(API_KEY)
                    .build(),
                APP_NAME,
            )
        FirebaseAuth.getInstance(app).useEmulator(HOST, AUTH_PORT)
        firestore(app)
        return app
    }

    private var configuredFirestore: FirebaseFirestore? = null

    /**
     * The app's Firestore, pointed at the emulator. A sign-out terminates the instance (M1-14 step 2) and `getInstance`
     * then makes a new one, so each new instance is pointed at the emulator here before anything uses it.
     */
    @Synchronized
    fun firestore(app: FirebaseApp): FirebaseFirestore {
        val instance = FirebaseFirestore.getInstance(app)
        if (instance !== configuredFirestore) {
            instance.useEmulator(HOST, FIRESTORE_PORT)
            configuredFirestore = instance
        }
        return instance
    }

    private var configuredUnreachable: FirebaseFirestore? = null

    /**
     * A Firestore that cannot reach its server, as a phone with no connection: its own app, pointed at a port nothing
     * listens on. `disableNetwork()` is not that: it stops the listen and write streams only, and a transaction's
     * commit is a call of its own that still reaches the emulator.
     */
    @Synchronized
    fun unreachableFirestore(context: Context): FirebaseFirestore {
        val existing = FirebaseApp.getApps(context).firstOrNull { it.name == UNREACHABLE_APP_NAME }
        val app =
            existing
                ?: FirebaseApp.initializeApp(context, app(context).options, UNREACHABLE_APP_NAME)
        val instance = FirebaseFirestore.getInstance(app)
        if (instance !== configuredUnreachable) {
            instance.useEmulator(HOST, UNREACHABLE_PORT)
            configuredUnreachable = instance
        }
        return instance
    }

    /** Replaces the Firestore emulator's rules with allow-all ones, for a test of the plumbing and not of the rules. */
    fun loadAllowAllRules() = putRules(ALLOW_ALL_RULES)

    /** Puts back the project's own rules (`firebase/firestore.rules`, synced into the test APK's assets). */
    fun restoreProjectRules() {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        putRules(assets.open(RULES_FILE).bufferedReader().use { it.readText() })
    }

    /**
     * Disables [uid]'s account, as an administrator would (the Auth emulator takes the token `owner` as admin access).
     * The session on the phone lasts until Firebase next refreshes its token, which the emulator then refuses
     * (`USER_DISABLED`).
     */
    fun disableUser(uid: String) =
        send(
            "POST",
            URL("http://$HOST:$AUTH_PORT/identitytoolkit.googleapis.com/v1/projects/$PROJECT_ID/accounts:update"),
            JSONObject().put("localId", uid).put("disableUser", true),
            "Disabling the user",
            authorization = "Bearer owner",
        )

    /**
     * Commits [writes] (REST `Write` objects naming documents by their path) past the rules, as an administrator: the
     * Firestore emulator takes the token `owner` as admin access. For another phone's write while this one is offline.
     */
    fun commitAsAdmin(vararg writes: JSONObject) =
        send(
            "POST",
            URL("http://$HOST:$FIRESTORE_PORT/v1/$DOCUMENTS:commit"),
            JSONObject().put("writes", JSONArray(writes.toList())),
            "Committing as an administrator",
            authorization = "Bearer owner",
        )

    /** A REST document name. */
    fun document(path: String) = "$DOCUMENTS/$path"

    /** Turns email enumeration protection on (as in the real project, M1-O1, M1.md R1) or off (the default). */
    fun emailPrivacy(on: Boolean) {
        val url = URL("http://$HOST:$AUTH_PORT/emulator/v1/projects/$PROJECT_ID/config")
        val privacy = JSONObject().put("enableImprovedEmailPrivacy", on)
        send("PATCH", url, JSONObject().put("emailPrivacyConfig", privacy), "Setting email privacy")
    }

    /** The codes of the emails the Auth emulator "sent" to [email] (`VERIFY_EMAIL`, `PASSWORD_RESET`), oldest first. */
    fun oobCodes(
        email: String,
        requestType: String,
    ): List<String> {
        val url = URL("http://$HOST:$AUTH_PORT/emulator/v1/projects/$PROJECT_ID/oobCodes")
        val codes =
            JSONObject(send("GET", url, null, "Reading the sent emails")).optJSONArray("oobCodes") ?: JSONArray()
        return (0 until codes.length())
            .map { codes.getJSONObject(it) }
            .filter { it.getString("email") == email && it.getString("requestType") == requestType }
            .map { it.getString("oobCode") }
    }

    /** Opens the link of a verification email, as the user does in their mail app. */
    fun openVerificationLink(code: String) {
        send("POST", identityToolkit("accounts:update"), JSONObject().put("oobCode", code), "Verifying the email")
    }

    /** Sets [password] through the link of a reset email, as the user does on Firebase's action page. */
    fun resetPassword(
        code: String,
        password: String,
    ) {
        val body = JSONObject().put("oobCode", code).put("newPassword", password)
        send("POST", identityToolkit("accounts:resetPassword"), body, "Resetting the password")
    }

    /** The accounts with [email], as an administrator sees them (`localId`, `providerUserInfo`). */
    fun accounts(email: String): JSONArray {
        val url = URL("http://$HOST:$AUTH_PORT/identitytoolkit.googleapis.com/v1/projects/$PROJECT_ID/accounts:lookup")
        val body = JSONObject().put("email", JSONArray().put(email))
        val answer = JSONObject(send("POST", url, body, "Looking up the account", authorization = "Bearer owner"))
        return answer.optJSONArray("users") ?: JSONArray()
    }

    /** Whether the Auth emulator still holds the account [uid], as an administrator sees it. */
    fun accountExists(uid: String): Boolean {
        val url = URL("http://$HOST:$AUTH_PORT/identitytoolkit.googleapis.com/v1/projects/$PROJECT_ID/accounts:lookup")
        val body = JSONObject().put("localId", JSONArray().put(uid))
        val answer = JSONObject(send("POST", url, body, "Looking up the account", authorization = "Bearer owner"))
        return (answer.optJSONArray("users")?.length() ?: 0) > 0
    }

    private fun identityToolkit(method: String) =
        URL("http://$HOST:$AUTH_PORT/identitytoolkit.googleapis.com/v1/$method?key=$API_KEY")

    private fun putRules(rules: String) =
        send(
            "PUT",
            URL("http://$HOST:$FIRESTORE_PORT/emulator/v1/projects/$PROJECT_ID:securityRules"),
            JSONObject().put("rules", JSONObject().put("files", JSONArray().put(file(rules)))),
            "Loading rules",
        )

    /** Answers the response body. */
    private fun send(
        method: String,
        url: URL,
        body: JSONObject?,
        what: String,
        authorization: String? = null,
    ): String {
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.setRequestProperty("Content-Type", "application/json")
            authorization?.let { connection.setRequestProperty("Authorization", it) }
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            check(connection.responseCode == HttpURLConnection.HTTP_OK) {
                "$what failed: HTTP ${connection.responseCode}"
            }
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun file(rules: String) =
        JSONObject()
            .put("name", RULES_FILE)
            .put("content", rules)
}
