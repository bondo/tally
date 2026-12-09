package dk.bjarkebjarke.tally

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet

/**
 * M2-42: the benchmark build's Auth and Firestore talk to the Firebase emulator suite (project demo-tally, the
 * google-services stand-in) on the machine that runs the Android emulator, 10.0.2.2 from inside it, at the ports Gradle
 * gives (firebase/firebase.json's unless -Ptally.benchmark.authPort or firestorePort moves them). Only this build's
 * network security config allows the plain HTTP, and to that host alone.
 */
@Module
@InstallIn(SingletonComponent::class)
object EmulatorSuiteModule {
    private const val HOST = "10.0.2.2"

    @Provides
    @IntoSet
    fun emulatorSuite(): FirebaseEndpoints =
        FirebaseEndpoints { app ->
            FirebaseAuth.getInstance(app).useEmulator(HOST, BuildConfig.AUTH_EMULATOR_PORT)
            FirebaseFirestore.getInstance(app).useEmulator(HOST, BuildConfig.FIRESTORE_EMULATOR_PORT)
        }
}
