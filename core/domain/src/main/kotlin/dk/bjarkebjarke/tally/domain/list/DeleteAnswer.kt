package dk.bjarkebjarke.tally.domain.list

/**
 * What the server answered a step of a list's delete that failed, or the read of the list after it (PLAN 3.1 Delete
 * list; M3-12.1.3.1).
 */
sealed interface DeleteAnswer {
    /** Refused: the list is gone, or not this user's to read or change any more, which a client cannot tell apart. */
    data object Denied : DeleteAnswer

    /** There is no such list: another finisher deleted it just then. */
    data object NoList : DeleteAnswer

    /** Any other failure: offline, an instance a sign-out terminated, too little free space ([FreeSpace]), an error. */
    data object None : DeleteAnswer

    /** The list, as written by an app of [schemaVersion]; [deleting]: its flag is on the server. */
    data class Found(
        val deleting: Boolean,
        val schemaVersion: Long?,
    ) : DeleteAnswer

    /** Whether the list is read again after a step that failed so; else the pass ends as [ListDeletion.Left]. */
    fun readsAgain(): Boolean = this == Denied || this == NoList

    /** How the delete ended when the read of the list says so: null while still flagged, so that the pass goes on. */
    fun ended(): ListDeletion? =
        when (this) {
            Denied, NoList -> {
                ListDeletion.Deleted
            }

            None -> {
                ListDeletion.Left
            }

            is Found -> {
                when {
                    deleting -> null
                    !ListSchema.editable(schemaVersion) -> ListDeletion.ReadOnly
                    else -> ListDeletion.Failed
                }
            }
        }
}
