package dk.bjarkebjarke.tally.data.list

import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.ListenSource
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SnapshotMetadata
import com.google.firebase.firestore.Source

/** What a listener follows: [register] starts it, on the server or on the phone's copy, and [read] reads that copy. */
internal class Followed<S : Any>(
    val metadata: (S) -> SnapshotMetadata,
    val read: () -> Task<S>,
    val register: (ListenSource, EventListener<S>) -> ListenerRegistration,
)

/** The document [ref] gives, which can throw on an instance a sign-out terminated. */
internal fun document(ref: () -> DocumentReference) =
    Followed(DocumentSnapshot::getMetadata, { ref().get(Source.CACHE) }) { source, listener ->
        listenTo(ref(), source, listener)
    }
