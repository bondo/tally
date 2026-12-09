package dk.bjarkebjarke.tally

import com.google.firebase.auth.FirebaseAuth
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import dk.bjarkebjarke.tally.data.session.FirestoreEmulator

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

    /** Auth's instance lives as long as the process, so once is enough. */
    @Provides
    @IntoSet
    fun authEmulator(): FirebaseEndpoints =
        FirebaseEndpoints { app -> FirebaseAuth.getInstance(app).useEmulator(HOST, BuildConfig.AUTH_EMULATOR_PORT) }

    /** Every Firestore instance, also each new one after a sign-out's clear (R1-01 of PR 757). */
    @Provides
    fun firestoreEmulator(): FirestoreEmulator = FirestoreEmulator(HOST, BuildConfig.FIRESTORE_EMULATOR_PORT)
}
