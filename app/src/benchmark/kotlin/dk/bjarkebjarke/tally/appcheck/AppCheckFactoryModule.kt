package dk.bjarkebjarke.tally.appcheck

import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.appcheck.AppCheckProvider
import com.google.firebase.appcheck.AppCheckProviderFactory
import com.google.firebase.appcheck.AppCheckToken
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit

/**
 * M2-42: the emulator suite checks no App Check token, so this provider makes no network call (no attestation or
 * exchange round trip in the startup figures); its placeholder never reaches Firebase's servers.
 */
@Module
@InstallIn(SingletonComponent::class)
object AppCheckFactoryModule {
    @Provides
    fun factory(): AppCheckProviderFactory = AppCheckProviderFactory { NoNetworkProvider }
}

private object NoNetworkProvider : AppCheckProvider {
    override fun getToken(): Task<AppCheckToken> = Tasks.forResult(PlaceholderToken())
}

/** Valid for an hour, like a real token: App Check asks the provider again before it ends. */
private class PlaceholderToken : AppCheckToken() {
    private val expireTimeMillis = System.currentTimeMillis() + TimeUnit.HOURS.toMillis(1)

    override fun getToken(): String = "benchmark-placeholder"

    override fun getExpireTimeMillis(): Long = expireTimeMillis
}
