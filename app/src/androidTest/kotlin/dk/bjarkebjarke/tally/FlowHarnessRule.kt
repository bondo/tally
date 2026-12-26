package dk.bjarkebjarke.tally

import android.app.Application
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.components.SingletonComponent
import dk.bjarkebjarke.tally.account.PreferencesCrashReports
import dk.bjarkebjarke.tally.domain.session.LocalUserData
import dk.bjarkebjarke.tally.domain.session.SignedOutCleanup
import dk.bjarkebjarke.tally.testing.endAndAwait
import dk.bjarkebjarke.tally.testing.endStep
import dk.bjarkebjarke.tally.testing.stuckReport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.util.concurrent.TimeUnit

@EntryPoint
@InstallIn(SingletonComponent::class)
interface AppSetUpEntryPoint {
    fun appCheckFactory(): com.google.firebase.appcheck.AppCheckProviderFactory

    fun crashReports(): PreferencesCrashReports

    fun firebaseEndpoints(): Set<@JvmSuppressWildcards FirebaseEndpoints>

    @ApplicationScope
    fun applicationScope(): CoroutineScope

    fun localUserData(): LocalUserData

    fun signedOutCleanup(): SignedOutCleanup
}

/**
 * M2-50.3: the rule every flow test starts with, before any activity rule: Hilt's component for the test, then the
 * application's
 * own start-up work ([AppSetUp]: App Check, the emulator endpoints, crash reports) on it, as TallyApplication.onCreate
 * runs it.
 * Carried over between tests in the process: Auth's emulator setting, the App Check factory. Firestore's
 * default instance is terminated before each test. Everything of a test's graph ends with it, its application
 * scope (the sign-out watchers) included.
 */
class FlowHarnessRule(
    private val hilt: HiltAndroidRule,
) : TestRule {
    override fun apply(
        base: Statement,
        description: Description,
    ): Statement =
        RuleChain
            .outerRule(hilt)
            .around(
                TestRule { inner, _ ->
                    object : Statement() {
                        override fun evaluate() {
                            hilt.inject()
                            val app = ApplicationProvider.getApplicationContext<Application>()
                            val graph = EntryPointAccessors.fromApplication(app, AppSetUpEntryPoint::class.java)
                            synchronized(FlowHarnessRule) {
                                if (!started) {
                                    AppSetUp.run(
                                        app,
                                        graph.appCheckFactory(),
                                        graph.crashReports(),
                                        graph.firebaseEndpoints(),
                                    )
                                    started = true
                                }
                            }
                            // R2-01 of PR 807: a graph points the instance it gets, which fails on one an earlier
                            // test left initialised. Terminating it drops it from the registry (a new getInstance()).
                            Tasks.await(
                                FirebaseFirestore.getInstance().terminate(),
                                TERMINATE_SECONDS,
                                TimeUnit.SECONDS,
                            )
                            val failure = runCatching { inner.evaluate() }.exceptionOrNull()
                            val endFailure = runCatching { endSession(graph) }.exceptionOrNull()
                            // The test's own failure is the one reported; the end's rides along (R1-03).
                            if (failure != null) {
                                endFailure?.let(failure::addSuppressed)
                                throw failure
                            }
                            if (endFailure != null) throw endFailure
                        }
                    }
                },
            ).apply(base, description)

    /**
     * #1074: the sign-out a test ends with (its @After) makes the graph's SignedOutCleanup terminate the Firestore
     * instance and delete its files, a clear that outlives the cancel of the test's application scope (it is
     * NonCancellable). The next test's start-up then asked the registry for an instance (a new one, which opens the
     * same SQLite files) while that clear still deleted them: `SQLITE_READONLY_DBMOVED` in the new client's start, an
     * SDK panic that killed the process. So the test's own end clears first and waits: sign out, clear, then cancel
     * the scope and join it. A wait for the cleanup's lock is not enough (#1466): a clear that has not taken it yet is
     * not waited for, and the join covers every coroutine of the application scope (no other scope, a view model's
     * say). The lock is still waited for after it: a sign-in's clear runs under it outside that scope.
     */
    private fun endSession(graph: AppSetUpEntryPoint) {
        FirebaseAuth.getInstance().signOut()
        runBlocking {
            val cleared = runCatching { bounded("the clear of the local data") { clearLocalData(graph) } }
            // The graph's watchers (SignedOutCleanup) end with their test, also when the clear failed.
            val ended =
                runCatching {
                    bounded("the end of the application scope") { graph.applicationScope().endAndAwait() }
                    bounded("the wait for the signed-out cleanup") { graph.signedOutCleanup().cleared() }
                }
            // The first failure is the one reported; the second rides along.
            cleared.exceptionOrNull()?.let { first ->
                ended.exceptionOrNull()?.let(first::addSuppressed)
                throw first
            }
            ended.getOrThrow()
        }
    }

    /**
     * A test may leave the default Firestore instance initialised outside the graph (FirestoreCarryOverTest), which
     * the graph's session cannot point: terminating it first drops it from the registry, as the start does.
     */
    private suspend fun clearLocalData(graph: AppSetUpEntryPoint) {
        try {
            graph.localUserData().clear()
        } catch (expected: IllegalStateException) {
            Tasks.await(FirebaseFirestore.getInstance().terminate(), TERMINATE_SECONDS, TimeUnit.SECONDS)
            graph.localUserData().clear()
        }
    }

    /**
     * The clear is NonCancellable at every layer: only a wait in another scope can give up on it at the limit. The
     * next test then finds the files still open, so a timeout says what was running (M2-360, #1651).
     */
    private suspend fun <T> bounded(
        step: String,
        work: suspend () -> T,
    ): T = endStep(step, CLEAR_MILLIS, ::seenWhenStuck, work)

    private fun seenWhenStuck(): String {
        // The threads first: the shell command takes a while.
        val threads = Thread.getAllStackTraces().map { (thread, stack) -> thread.name to stack }
        return stuckReport(tcpConnections(), threads)
    }

    private companion object {
        var started = false
        const val TERMINATE_SECONDS = 10L
        const val CLEAR_MILLIS = 30_000L
    }
}

/**
 * The device's TCP connections, read as the shell: an app may not read them itself. With `-a`: toybox otherwise leaves
 * out remote ports by their number, Auth's 9099 among them. With `-W`: it otherwise cuts an address at 23 characters.
 */
internal fun tcpConnections(): String =
    ParcelFileDescriptor
        .AutoCloseInputStream(
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("netstat -atnW"),
        ).use { it.readBytes().decodeToString() }
