package dk.bjarkebjarke.tally.account

import android.content.Context
import com.google.firebase.crashlytics.FirebaseCrashlytics
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dk.bjarkebjarke.tally.domain.account.CrashReports
import javax.inject.Singleton

/** M1-122: the Crashlytics opt-in. A test replaces this module with a fake [CrashReports]. */
@Module
@InstallIn(SingletonComponent::class)
object AccountModule {
    @Provides
    @Singleton
    fun preferencesCrashReports(
        @ApplicationContext context: Context,
    ): PreferencesCrashReports =
        PreferencesCrashReports(context) { FirebaseCrashlytics.getInstance().setCrashlyticsCollectionEnabled(it) }

    @Provides
    fun crashReports(crashReports: PreferencesCrashReports): CrashReports = crashReports
}
