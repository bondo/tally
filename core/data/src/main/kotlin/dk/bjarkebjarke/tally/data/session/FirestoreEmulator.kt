package dk.bjarkebjarke.tally.data.session

/** M2-42: the Firestore emulator a build connects to (the benchmark build's suite); none: Firebase's own endpoints. */
data class FirestoreEmulator(
    val host: String,
    val port: Int,
)

/**
 * M2-42 (R1-01 of PR 757): [make], each instance it answers [point]ed once before anything uses it. A
 * [FirestoreSession.clear] drops its instance and getInstance then answers a new one on Firebase's own endpoints; until
 * then it answers the same one, already in use, and Firestore refuses to point that again.
 */
class PointEachNew<T : Any>(
    private val make: () -> T,
    private val point: (T) -> Unit,
) : () -> T {
    private var last: T? = null

    @Synchronized
    override fun invoke(): T =
        make().also {
            if (it !== last) {
                point(it)
                last = it
            }
        }
}
