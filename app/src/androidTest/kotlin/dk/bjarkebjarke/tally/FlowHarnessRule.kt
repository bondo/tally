package dk.bjarkebjarke.tally

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.components.SingletonComponent
import dk.bjarkebjarke.tally.account.PreferencesCrashReports
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

@EntryPoint
@InstallIn(SingletonComponent::class)
interface AppSetUpEntryPoint {
    fun appCheckFactory(): com.google.firebase.appcheck.AppCheckProviderFactory

    fun crashReports(): PreferencesCrashReports

    fun firebaseEndpoints(): Set<@JvmSuppressWildcards FirebaseEndpoints>

    @ApplicationScope
    fun applicationScope(): CoroutineScope
}

/**
 * M2-50.3: the rule every flow test starts with, before any activity rule: Hilt's component for the test, then the
 * application's
 * own start-up work ([AppSetUp]: App Check, the emulator endpoints, crash reports) on it, as TallyApplication.onCreate
 * runs it.
 * Carried over between tests in the process: Auth's emulator setting, the App Check factory and Firestore's instance
 * registry. Everything of a test's graph ends with it, its application scope (the sign-out watchers) included.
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
                            try {
                                inner.evaluate()
                            } finally {
                                // The graph's watchers (SignedOutCleanup) end with their test.
                                graph.applicationScope().cancel()
                            }
                        }
                    }
                },
            ).apply(base, description)

    private companion object {
        var started = false
    }
}
