package dk.bjarkebjarke.tally

import com.google.firebase.FirebaseApp
import dagger.BindsOptionalOf
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.Multibinds
import dk.bjarkebjarke.tally.data.session.FirestoreEmulator

/**
 * M2-42: where Firebase's services connect, once per process: TallyApplication applies every bound one after it
 * installed App Check and before the first Auth call. Firestore makes a new instance after each sign-out, so it takes
 * its emulator per instance instead ([FirestoreEmulator] below). Main binds neither, so debug and release keep
 * Firebase's own endpoints; only the benchmark build binds the emulator suite (src/benchmark's EmulatorSuiteModule).
 */
fun interface FirebaseEndpoints {
    fun apply(app: FirebaseApp)
}

@Module
@InstallIn(SingletonComponent::class)
interface FirebaseEndpointsModule {
    @Multibinds
    fun firebaseEndpoints(): Set<FirebaseEndpoints>

    /** M2-42 (R1-01 of PR 757): SessionModule's Firestore session connects every instance it makes there. */
    @BindsOptionalOf
    fun firestoreEmulator(): FirestoreEmulator
}
