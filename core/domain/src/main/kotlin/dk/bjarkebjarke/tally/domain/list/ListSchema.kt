package dk.bjarkebjarke.tally.domain.list

/** The list schema version this app knows, and the read-only gate for a newer one (M2-80, decision 7578582042). */
object ListSchema {
    /** The `schemaVersion` this app writes on a list it creates. */
    const val KNOWN_VERSION = 1

    /** Stub: off by one on purpose, so the boundary test fails first. */
    fun editable(
        stored: Long?,
        known: Int = KNOWN_VERSION,
    ): Boolean = stored == null || stored <= known + 1L
}
