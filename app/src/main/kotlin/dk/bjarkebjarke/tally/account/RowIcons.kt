package dk.bjarkebjarke.tally.account

/**
 * The icons of a row (wireframe 18): [leading] says what it is about, [trailing] what touching it does (a chevron
 * opens a screen, a pencil edits). A row without a [leading] one keeps its place, so the titles line up.
 */
internal data class RowIcons(
    val leading: Int? = null,
    val trailing: Int? = null,
)
