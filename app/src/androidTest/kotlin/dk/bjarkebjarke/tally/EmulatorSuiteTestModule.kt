package dk.bjarkebjarke.tally

import com.google.android.gms.tasks.Tasks
import com.google.firebase.appcheck.AppCheckProvider
import com.google.firebase.appcheck.AppCheckProviderFactory
import com.google.firebase.appcheck.AppCheckToken
import com.google.firebase.auth.FirebaseAuth
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.hilt.testing.TestInstallIn
import dagger.multibindings.IntoSet
import dk.bjarkebjarke.tally.appcheck.AppCheckFactoryModule
import dk.bjarkebjarke.tally.data.session.FirestoreEmulator
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import java.util.concurrent.TimeUnit

/**
 * M2-50.3: Auth and Firestore on the emulator suite (project demo-tally) on the host, at the ports of
 * firebase/firebase.json
 * (the ui job runs the suite on them). Like src/benchmark's EmulatorSuiteModule; debug binds neither.
 */
@Module
@InstallIn(SingletonComponent::class)
object EmulatorSuiteTestModule {
    @Provides
    @IntoSet
    fun authEmulator(): FirebaseEndpoints =
        FirebaseEndpoints { app -> FirebaseAuth.getInstance(app).useEmulator(HOST, EmulatorRest.AUTH_PORT) }

    @Provides
    fun firestoreEmulator(): FirestoreEmulator = FirestoreEmulator(HOST, EmulatorRest.FIRESTORE_PORT)

    private const val HOST = "10.0.2.2"
}

/**
 * The emulator suite checks no App Check token: no attestation round trip, a placeholder that never leaves the
 * phone.
 */
@Module
@TestInstallIn(components = [SingletonComponent::class], replaces = [AppCheckFactoryModule::class])
object NoNetworkAppCheckModule {
    @Provides
    fun factory(): AppCheckProviderFactory = AppCheckProviderFactory { NoNetworkProvider }
}

private object NoNetworkProvider : AppCheckProvider {
    override fun getToken() =
        Tasks.forResult<AppCheckToken>(
            object : AppCheckToken() {
                override fun getToken() = "flow-test-placeholder"

                override fun getExpireTimeMillis() = System.currentTimeMillis() + TimeUnit.HOURS.toMillis(1)
            },
        )
}
