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

/**
 * M2-42: the benchmark build runs on the Firebase emulator suite, which checks no App Check token, so its provider
 * makes no network call: neither Play Integrity's attestation nor the debug provider's exchange, which would add
 * round trips the startup figures must not hold. Its placeholder token never reaches Firebase's servers.
 */
@Module
@InstallIn(SingletonComponent::class)
object AppCheckFactoryModule {
    @Provides
    fun factory(): AppCheckProviderFactory = AppCheckProviderFactory { NoNetworkProvider }
}

private object NoNetworkProvider : AppCheckProvider {
    override fun getToken(): Task<AppCheckToken> =
        Tasks.forResult(
            PlaceholderToken(System.currentTimeMillis() + LIFETIME_MS),
        )
}

private class PlaceholderToken(
    private val expireTimeMillis: Long,
) : AppCheckToken() {
    override fun getToken(): String = "benchmark-placeholder"

    override fun getExpireTimeMillis(): Long = expireTimeMillis
}

private const val LIFETIME_MS = 60 * 60 * 1000L
