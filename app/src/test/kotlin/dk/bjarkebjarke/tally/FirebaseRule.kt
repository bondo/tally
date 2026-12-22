package dk.bjarkebjarke.tally

import com.google.firebase.FirebaseApp
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import org.junit.rules.ExternalResource
import org.robolectric.RuntimeEnvironment

/** Starts Firebase for a test whose application does not (the Hilt test application), as TallyApplication does. */
class FirebaseRule : ExternalResource() {
    override fun before() {
        FirebaseApp.initializeApp(RuntimeEnvironment.getApplication())
    }
}

/** Ends the Firestore instance that [session] answers. */
fun closeFirestore(session: FirestoreSession = FirestoreSession()) {
    val newInstance = session.javaClass.getDeclaredField("newInstance").apply { isAccessible = true }
    val instance = checkNotNull((newInstance.get(session) as () -> Any?)())
    instance.javaClass.getMethod("terminate").invoke(instance)
}
