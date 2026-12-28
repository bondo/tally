package dk.bjarkebjarke.tally.totp

import android.os.Looper
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import dk.bjarkebjarke.tally.data.session.FirebaseTotpMultiFactor
import dk.bjarkebjarke.tally.domain.session.TotpAnswer
import dk.bjarkebjarke.tally.domain.session.TotpCode
import dk.bjarkebjarke.tally.testing.NetworkAccessBlockedException
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLConnection
import java.net.URLStreamHandler
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

// trace: M2-395 AUTH-09.2

/**
 * M2-395 (issue 1819): [FirebaseTotpMultiFactor]'s enrollment over the real Firebase Auth SDK ([FakedAuthSdk]).
 */
@RunWith(RobolectricTestRunner::class)
class TotpEnrolSdkTest {
    @get:Rule
    val sdk = FakedAuthSdk()
    private lateinit var totp: FirebaseTotpMultiFactor

    @Before
    fun setUp() {
        totp = FirebaseTotpMultiFactor(sdk.auth)
        sdk.await { sdk.auth.signInWithEmailAndPassword(EMAIL, PASSWORD) }
        sdk.waitFor { sdk.auth.currentUser != null }
    }

    @Test
    fun aCorrectCodeTurnsTheFactorOn() {
        sdk.await { totp.startEnrollment().answer } shouldBe TotpAnswer.Done

        sdk.await { totp.finishEnrollment(CODE) } shouldBe TotpAnswer.Done

        sdk.await { totp.isEnrolled() } shouldBe true
        FakeIdentityToolkit.finalized shouldBe listOf(SENT)
    }

    @Test
    fun aWrongCodeIsAnAnswerAndTheSameKeyTakesTheNextOne() {
        sdk.await { totp.startEnrollment().answer } shouldBe TotpAnswer.Done
        FakeIdentityToolkit.finalizeError = "INVALID_CODE"

        sdk.await { totp.finishEnrollment(CODE) } shouldBe TotpAnswer.WrongCode

        FakeIdentityToolkit.finalizeError = null
        sdk.await { totp.finishEnrollment(CODE) } shouldBe TotpAnswer.Done
        FakeIdentityToolkit.finalized shouldBe listOf(SENT, SENT)
    }

    @Test
    fun aRefusedFinishIsAnAnswer() {
        sdk.await { totp.startEnrollment().answer } shouldBe TotpAnswer.Done
        FakeIdentityToolkit.finalizeError = "SESSION_EXPIRED"

        sdk.await { totp.finishEnrollment(CODE) } shouldBe TotpAnswer.Failed

        sdk.await { totp.isEnrolled() } shouldBe false
    }

    @Test
    fun aKeyAnswerWithAPartMissingIsFailedNotThrown() {
        FakeIdentityToolkit.leftOut = "sessionInfo"

        sdk.await { totp.startEnrollment().answer } shouldBe TotpAnswer.Failed
    }

    private companion object {
        val CODE = requireNotNull(TotpCode.parse("123456"))

        /** The factor's name, the key's session and the code, as the server gets them. */
        val SENT = Triple("Authenticator app", "session", "123456")
    }
}

/**
 * The real Firebase Auth SDK over a faked Identity Platform, for what the Auth emulator cannot do (TOTP). The server is
 * faked in this JVM, as the test JVM opens no socket. The SDK checks some arguments on a thread of its own, where an
 * exception ends the app and no `catch` of ours sees it: [await] fails on such a one.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FakedAuthSdk : ExternalResource() {
    private val uncaught = CopyOnWriteArrayList<Throwable>()
    private var handlerBefore: Thread.UncaughtExceptionHandler? = null
    lateinit var auth: FirebaseAuth
        private set

    override fun before() {
        FakeIdentityToolkit.install()
        val options =
            FirebaseOptions
                .Builder()
                .setApiKey("fake-key")
                .setApplicationId("1:1:android:1")
                .setProjectId("demo-totp")
                .build()
        val app =
            FirebaseApp.initializeApp(
                RuntimeEnvironment.getApplication(),
                options,
                "totp-sdk-${UUID.randomUUID()}",
            )
        auth = FirebaseAuth.getInstance(app)
        auth.useEmulator("totp.invalid", 9099)
        // Last: `after` does not run when `before` throws.
        handlerBefore = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, thrown -> uncaught += thrown }
    }

    override fun after() {
        Thread.setDefaultUncaughtExceptionHandler(handlerBefore)
        auth.signOut()
        FakeIdentityToolkit.reset()
    }

    /** [call]'s result; fails on what it throws, on an exception no one catches and when it never answers. */
    fun <T> await(call: suspend () -> T): T {
        val result = CoroutineScope(SupervisorJob()).async { call() }
        waitFor { result.isCompleted }
        return result.getCompleted()
    }

    fun waitFor(done: () -> Boolean) {
        val end = System.nanoTime() + LIMIT_NANOS
        while (!done() && uncaught.isEmpty() && System.nanoTime() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(POLL_MS)
        }
        uncaught.toList() shouldBe emptyList()
        done() shouldBe true
    }

    private companion object {
        const val LIMIT_NANOS = 10_000_000_000L
        const val POLL_MS = 10L
    }
}

internal const val EMAIL = "sam@example.com"
internal const val PASSWORD = "password123"

/**
 * Identity Platform's answers, for the SDK's `http` calls. `java.net.URL` takes one factory for the life of the JVM and
 * its handler cannot hand a call back, so any other `http` call fails as it did before: the test JVM opens no socket.
 */
internal object FakeIdentityToolkit {
    var finalizeError: String? = null
    var leftOut: String? = null

    /** The account has a TOTP factor: a password sign-in then answers with the second step, not with tokens. */
    var enrolled = false
    var signInError: String? = null
    var withdrawError: String? = null
    val finalized = mutableListOf<Triple<String, String, String>>()

    /** Each code step of a sign-in: the pending credential, the factor's id and the code. */
    val signInSteps = mutableListOf<Triple<String, String, String>>()

    /** The factor's id of each turn-off the server was asked for. */
    val withdrawn = mutableListOf<String>()
    private var installed = false

    const val PENDING = "pending"
    const val FACTOR_ID = "factor"

    fun install() {
        if (installed) return
        URL.setURLStreamHandlerFactory { protocol -> if (protocol == "http") Handler else null }
        installed = true
    }

    fun reset() {
        finalizeError = null
        leftOut = null
        signInError = null
        withdrawError = null
        finalized.clear()
        signInSteps.clear()
        withdrawn.clear()
        enrolled = false
    }

    private object Handler : URLStreamHandler() {
        override fun openConnection(url: URL): URLConnection {
            if (url.host != "totp.invalid") throw NetworkAccessBlockedException("network blocked in tests: ${url.host}")
            return Connection(url)
        }
    }

    private class Connection(
        url: URL,
    ) : HttpURLConnection(url) {
        private val sent = ByteArrayOutputStream()
        private val answer by lazy { answer(url.path, sent.toString(Charsets.UTF_8.name())) }

        override fun getOutputStream() = sent

        override fun getResponseCode() = answer.first

        override fun getInputStream() = answer.second.byteInputStream()

        override fun getErrorStream() = answer.second.byteInputStream()

        override fun connect() = Unit

        override fun disconnect() = Unit

        override fun usingProxy() = false
    }

    private fun answer(
        path: String,
        body: String,
    ): Pair<Int, String> =
        when {
            path.endsWith("mfaEnrollment:start") -> {
                ok(JSONObject().put("totpSessionInfo", key()))
            }

            path.endsWith("mfaEnrollment:finalize") -> {
                record(JSONObject(body))
                finalizeError?.let { refused(it) }
                    ?: ok(tokens().put("totpAuthInfo", JSONObject())).also { enrolled = true }
            }

            path.endsWith("mfaSignIn:finalize") -> {
                signInStep(JSONObject(body))
            }

            path.endsWith("mfaEnrollment:withdraw") -> {
                withdraw(JSONObject(body))
            }

            path.endsWith("getAccountInfo") || path.endsWith("accounts:lookup") -> {
                ok(account())
            }

            path.endsWith("accounts:signInWithPassword") || path.endsWith("verifyPassword") -> {
                if (enrolled) {
                    ok(
                        JSONObject()
                            .put("localId", "sam")
                            .put("email", EMAIL)
                            .put("mfaPendingCredential", PENDING)
                            .put("mfaInfo", JSONArray().put(factor())),
                    )
                } else {
                    ok(tokens().put("localId", "sam").put("email", EMAIL))
                }
            }

            else -> {
                refused("NOT_FAKED $path")
            }
        }

    private fun record(request: JSONObject) {
        val verification = request.getJSONObject("totpVerificationInfo")
        finalized +=
            Triple(
                request.optString("displayName"),
                verification.getString("sessionInfo"),
                verification.getString("verificationCode"),
            )
    }

    private fun signInStep(request: JSONObject): Pair<Int, String> {
        signInSteps +=
            Triple(
                request.getString("mfaPendingCredential"),
                request.getString("mfaEnrollmentId"),
                request.getJSONObject("totpVerificationInfo").getString("verificationCode"),
            )
        return signInError?.let { refused(it) } ?: ok(tokens())
    }

    private fun withdraw(request: JSONObject): Pair<Int, String> {
        withdrawn += request.getString("mfaEnrollmentId")
        return withdrawError?.let { refused(it) } ?: ok(tokens()).also { enrolled = false }
    }

    private fun factor() =
        JSONObject()
            .put("totpInfo", JSONObject())
            .put("mfaEnrollmentId", FACTOR_ID)
            .put("enrolledAt", "2026-01-01T00:00:00Z")

    private fun ok(body: JSONObject) = HttpURLConnection.HTTP_OK to body.toString()

    private fun refused(message: String) =
        HttpURLConnection.HTTP_BAD_REQUEST to
            JSONObject().put("error", JSONObject().put("code", 400).put("message", message)).toString()

    private fun key(): JSONObject =
        JSONObject()
            .put("sharedSecretKey", "JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP")
            .put("verificationCodeLength", 6)
            .put("hashingAlgorithm", "SHA1")
            .put("periodSec", 30)
            .put("sessionInfo", "session")
            .put("finalizeEnrollmentTime", "2030-01-01T00:00:00Z")
            .apply { leftOut?.let { remove(it) } }

    private fun account(): JSONObject {
        val user = JSONObject().put("localId", "sam").put("email", EMAIL).put("emailVerified", true)
        if (enrolled) {
            user.append("mfaInfo", factor())
        }
        return JSONObject().append("users", user)
    }

    private fun tokens(): JSONObject {
        val now = System.currentTimeMillis() / 1000
        val claims =
            JSONObject()
                .put("sub", "sam")
                .put("iat", now)
                .put("exp", now + 3600)
                .put("auth_time", now)
                .put("firebase", JSONObject().put("sign_in_provider", "password"))
        val token = listOf("""{"alg":"RS256"}""", claims.toString(), "sig").joinToString(".") { encode(it) }
        return JSONObject().put("idToken", token).put("refreshToken", "refresh").put("expiresIn", "3600")
    }

    private fun encode(text: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(text.toByteArray())
}
