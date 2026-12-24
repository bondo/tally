package dk.bjarkebjarke.tally.account

import android.content.Context
import com.google.firebase.crashlytics.FirebaseCrashlytics
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dk.bjarkebjarke.tally.AppDispatchers
import dk.bjarkebjarke.tally.domain.account.CrashReports
import javax.inject.Singleton

/** M1-122: the Crashlytics opt-in. The view model takes the [CrashReports] interface, so its tests pass a fake. */
@Module
@InstallIn(SingletonComponent::class)
object AccountModule {
    @Provides
    @Singleton
    fun preferencesCrashReports(
        @ApplicationContext context: Context,
        dispatchers: AppDispatchers,
    ): PreferencesCrashReports =
        PreferencesCrashReports(
            context,
            { FirebaseCrashlytics.getInstance().setCrashlyticsCollectionEnabled(it) },
            ::deleteUnsentReports,
            dispatchers.io,
        )

    @Provides
    fun crashReports(crashReports: PreferencesCrashReports): CrashReports = crashReports

    /**
     * Crashlytics has no controller until it has started (a process it does not run in, or a unit test): there is no
     * report to delete then, and the start-up must not fail over it.
     */
    private fun deleteUnsentReports() {
        try {
            FirebaseCrashlytics.getInstance().deleteUnsentReports()
        } catch (_: NullPointerException) {
            // Not started: nothing is stored.
        }
    }
}
