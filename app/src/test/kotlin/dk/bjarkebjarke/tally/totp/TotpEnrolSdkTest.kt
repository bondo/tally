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
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Test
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
 * M2-395 (issue 1819): [FirebaseTotpMultiFactor] over the real Firebase Auth SDK, which the Auth emulator cannot do
 * for TOTP. Only the server is faked, in this JVM (the test JVM opens no socket), with the answers of Identity
 * Platform. The SDK checks some arguments on a thread of its own, where an exception ends the app and no `catch` of
 * ours sees it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class TotpEnrolSdkTest {
    private val uncaught = CopyOnWriteArrayList<Throwable>()
    private var handlerBefore: Thread.UncaughtExceptionHandler? = null
    private lateinit var auth: FirebaseAuth
    private lateinit var totp: FirebaseTotpMultiFactor

    @Before
    fun setUp() {
        handlerBefore = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, thrown -> uncaught += thrown }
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
        totp = FirebaseTotpMultiFactor(auth)
        await { auth.signInWithEmailAndPassword(EMAIL, "password123") }
        waitFor { auth.currentUser != null }
    }

    @After
    fun tearDown() {
        Thread.setDefaultUncaughtExceptionHandler(handlerBefore)
        if (::auth.isInitialized) auth.signOut()
        FakeIdentityToolkit.reset()
    }

    @Test
    fun aCorrectCodeTurnsTheFactorOn() {
        await { totp.startEnrollment().answer } shouldBe TotpAnswer.Done

        await { totp.finishEnrollment(CODE) } shouldBe TotpAnswer.Done

        await { totp.isEnrolled() } shouldBe true
        FakeIdentityToolkit.finalized shouldBe listOf(SENT)
    }

    @Test
    fun aWrongCodeIsAnAnswerAndTheSameKeyTakesTheNextOne() {
        await { totp.startEnrollment().answer } shouldBe TotpAnswer.Done
        FakeIdentityToolkit.finalizeError = "INVALID_CODE"

        await { totp.finishEnrollment(CODE) } shouldBe TotpAnswer.WrongCode

        FakeIdentityToolkit.finalizeError = null
        await { totp.finishEnrollment(CODE) } shouldBe TotpAnswer.Done
        FakeIdentityToolkit.finalized shouldBe listOf(SENT, SENT)
    }

    @Test
    fun aRefusedFinishIsAnAnswer() {
        await { totp.startEnrollment().answer } shouldBe TotpAnswer.Done
        FakeIdentityToolkit.finalizeError = "SESSION_EXPIRED"

        await { totp.finishEnrollment(CODE) } shouldBe TotpAnswer.Failed

        await { totp.isEnrolled() } shouldBe false
    }

    @Test
    fun aKeyAnswerWithAPartMissingIsFailedNotThrown() {
        FakeIdentityToolkit.leftOut = "sessionInfo"

        await { totp.startEnrollment().answer } shouldBe TotpAnswer.Failed
    }

    /** [call]'s result; fails on what it throws, on an exception no one catches and when it never answers. */
    private fun <T> await(call: suspend () -> T): T {
        val result = CoroutineScope(SupervisorJob()).async { call() }
        waitFor { result.isCompleted }
        return result.getCompleted()
    }

    private fun waitFor(done: () -> Boolean) {
        val end = System.nanoTime() + LIMIT_NANOS
        while (!done() && uncaught.isEmpty() && System.nanoTime() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(POLL_MS)
        }
        uncaught.toList() shouldBe emptyList()
        done() shouldBe true
    }

    private companion object {
        val CODE = requireNotNull(TotpCode.parse("123456"))
        const val LIMIT_NANOS = 10_000_000_000L
        const val POLL_MS = 10L

        /** The factor's name, the key's session and the code, as the server gets them. */
        val SENT = Triple("Authenticator app", "session", "123456")
    }
}

private const val EMAIL = "sam@example.com"

/**
 * Identity Platform's answers, for the SDK's `http` calls. `java.net.URL` takes one factory for the life of the JVM and
 * its handler cannot hand a call back, so any other `http` call fails as it did before: the test JVM opens no socket.
 */
private object FakeIdentityToolkit {
    var finalizeError: String? = null
    var leftOut: String? = null
    val finalized = mutableListOf<Triple<String, String, String>>()
    private var enrolled = false
    private var installed = false

    fun install() {
        if (installed) return
        URL.setURLStreamHandlerFactory { protocol -> if (protocol == "http") Handler else null }
        installed = true
    }

    fun reset() {
        finalizeError = null
        leftOut = null
        finalized.clear()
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

            path.endsWith("getAccountInfo") || path.endsWith("accounts:lookup") -> {
                ok(account())
            }

            path.endsWith("accounts:signInWithPassword") || path.endsWith("verifyPassword") -> {
                ok(tokens().put("localId", "sam").put("email", EMAIL))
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
            val factor = JSONObject().put("totpInfo", JSONObject()).put("mfaEnrollmentId", "factor")
            user.append("mfaInfo", factor.put("enrolledAt", "2026-01-01T00:00:00Z"))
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
