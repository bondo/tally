package dk.bjarkebjarke.tally.appcheck

import android.app.Application
import android.os.Looper
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.appcheck.AppCheckProvider
import com.google.firebase.appcheck.AppCheckProviderFactory
import com.google.firebase.appcheck.AppCheckToken
import com.google.firebase.appcheck.FirebaseAppCheck
import dk.bjarkebjarke.tally.AppDispatchers
import dk.bjarkebjarke.tally.AppSetUp
import dk.bjarkebjarke.tally.account.AccountModule
import dk.bjarkebjarke.tally.deleteFirebaseApps
import dk.bjarkebjarke.tally.freshFirebase
import io.kotest.matchers.shouldBe
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

// trace: M2-398.2

private const val TOKEN = "token-of-the-installed-provider"
private const val DEADLINE_NANOS = 10_000_000_000L

/**
 * The start-up installs the App Check provider factory into the real library, which then answers a token request from
 * that factory's provider. The provider is this test's: the shipped ones (debug, Play Integrity) get their token from
 * the real project.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AppCheckInstallSdkTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    @Before
    fun startFirebase() = freshFirebase(app)

    @After
    fun stopFirebase() = deleteFirebaseApps(app)

    @Test
    fun theStartUpInstallsTheFactoryAndTheLibraryTakesItsTokens() {
        AppSetUp.run(app, factory, AccountModule.preferencesCrashReports(app, AppDispatchers()), emptySet())

        val task = FirebaseAppCheck.getInstance().getAppCheckToken(false)
        idleUntilComplete(task)

        task.result.token shouldBe TOKEN
    }

    /** The control: the token above comes from the installation, not from the library itself. */
    @Test
    fun withNothingInstalledTheLibraryHasNoToken() {
        val task = FirebaseAppCheck.getInstance().getAppCheckToken(false)
        idleUntilComplete(task)

        task.exception?.message shouldBe "No AppCheckProvider installed."
    }

    /** The library answers on the main looper, which this test runs on. */
    private fun idleUntilComplete(task: Task<*>) {
        val deadline = System.nanoTime() + DEADLINE_NANOS
        while (!task.isComplete) {
            check(System.nanoTime() < deadline) { "App Check did not answer" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.yield()
        }
    }

    private val factory =
        AppCheckProviderFactory {
            AppCheckProvider {
                Tasks.forResult(
                    object : AppCheckToken() {
                        override fun getToken() = TOKEN

                        override fun getExpireTimeMillis() = Long.MAX_VALUE
                    },
                )
            }
        }
}
