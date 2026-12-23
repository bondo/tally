package dk.bjarkebjarke.tally.account

/**
 * The icons of a row (wireframe 18): [leading] says what it is about, [trailing] what touching it does (a chevron
 * opens a screen, a pencil edits).
 */
internal data class RowIcons(
    val leading: Int,
    val trailing: Int? = null,
)
