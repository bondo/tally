package dk.bjarkebjarke.tally

import com.google.firebase.FirebaseApp
import dagger.BindsOptionalOf
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.Multibinds
import dk.bjarkebjarke.tally.data.session.FirestoreEmulator

/**
 * M2-42: where Auth connects, applied once by TallyApplication after App Check; Firestore takes [FirestoreEmulator]
 * per instance. Main binds neither (debug and release); only src/benchmark's EmulatorSuiteModule does.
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
