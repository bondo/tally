package dk.bjarkebjarke.tally.data.session

/** M2-42: the Firestore emulator a build connects to (the benchmark build's suite); none: Firebase's own endpoints. */
data class FirestoreEmulator(
    val host: String,
    val port: Int,
)

/** M2-42: [make], each instance it answers [point]ed once before anything uses it. */
class PointEachNew<T : Any>(
    private val make: () -> T,
    private val point: (T) -> Unit,
) : () -> T {
    override fun invoke(): T = make().also(point)
}
