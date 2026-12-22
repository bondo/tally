package dk.bjarkebjarke.tally.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import dk.bjarkebjarke.tally.testing.android.AuthDropReport
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.util.concurrent.TimeUnit

// trace: M2-139

/** #1209: [FirebaseEmulator.app]'s Auth tells [AuthDropReport] when it last answered. */
@RunWith(AndroidJUnit4::class)
class AuthDropReportEmulatorTest {
    @Test
    fun aDroppedAuthRequestIsReportedWithTheTimeSinceASignIn() {
        EmulatorRest.requireRunning()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val auth = FirebaseAuth.getInstance(FirebaseEmulator.app(instrumentation.targetContext))
        try {
            Tasks.await(auth.signInAnonymously(), TIMEOUT_S, TimeUnit.SECONDS)
            instrumentation.waitForIdleSync() // the token listener runs on the main thread
            val dropped = IOException("An internal error has occurred. [ unexpected end of stream ]")

            val report =
                AuthDropReport.SHARED
                    .explain(dropped)
                    .message
                    .orEmpty()

            assertTrue(report, report.contains(Regex("last Auth token change: \\d+ ms ago")))
        } finally {
            auth.signOut()
        }
    }

    private companion object {
        const val TIMEOUT_S = 30L
    }
}
