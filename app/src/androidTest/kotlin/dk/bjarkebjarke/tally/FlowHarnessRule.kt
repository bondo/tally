package dk.bjarkebjarke.tally

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.components.SingletonComponent
import dk.bjarkebjarke.tally.account.PreferencesCrashReports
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
}

/**
 * M2-50.3: the rule every flow test starts with, before any activity rule: Hilt's component for the test, then the
 * application's
 * own start-up work ([AppSetUp]: App Check, the emulator endpoints, crash reports) on it, as TallyApplication.onCreate
 * runs it.
 * Auth takes its emulator once per process; later tests find it set.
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
                            inner.evaluate()
                        }
                    }
                },
            ).apply(base, description)

    private companion object {
        var started = false
    }
}
