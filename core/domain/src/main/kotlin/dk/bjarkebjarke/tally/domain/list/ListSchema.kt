package dk.bjarkebjarke.tally.domain.list

/** The list schema version this app knows, and the read-only gate for a newer one (M2-80, decision 7578582042). */
object ListSchema {
    /** The `schemaVersion` this app writes on a list it creates. */
    const val KNOWN_VERSION = 1

    /**
     * Whether a list stored with [stored] may be written: missing (null, also a value that is not a whole number, which
     * the data layer reads as null), older and equal are editable; newer than [known] is read-only.
     */
    fun editable(
        stored: Long?,
        known: Int = KNOWN_VERSION,
    ): Boolean = stored == null || stored <= known
}
