package dk.bjarkebjarke.tally.data.list

/** The [ListDeletePass]es on one Firestore instance, one holder per session (M3-12.1.1). They take no turns yet. */
internal class DeletePasses {
    private val seen = mutableSetOf<String>()

    /** Runs [pass] on [listId]. */
    suspend fun <T> alone(
        listId: String,
        pass: suspend () -> T,
    ): T {
        synchronized(seen) { seen += listId }
        return pass()
    }

    fun clear() = synchronized(seen) { seen.clear() }
}
