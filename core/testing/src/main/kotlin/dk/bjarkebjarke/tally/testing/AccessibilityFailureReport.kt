package dk.bjarkebjarke.tally.testing

/**
 * One failed accessibility check: what failed and where (M2-97, #1008).
 * Bounds are the check's own text, e.g. "[0,0][1080,2400]".
 */
data class AccessibilityFailure(
    val check: String,
    val role: String?,
    val text: String?,
    val id: String?,
    val windowBounds: String,
    val touchBounds: String,
    val detail: String,
)

/** Stub: the test comes first (M2-97). */
object AccessibilityFailureReport {
    fun format(failure: AccessibilityFailure): String = failure.detail
}
