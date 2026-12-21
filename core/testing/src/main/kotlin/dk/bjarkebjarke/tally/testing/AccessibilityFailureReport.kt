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

/**
 * The failure message of an accessibility check. The CI log cut a long report at about 300 characters, so the check,
 * both bounds and the node come on the first line, with the node text clipped, and the long detail follows (clipped).
 */
object AccessibilityFailureReport {
    private const val TEXT_MAX = 60
    private const val DETAIL_MAX = 2_000

    fun format(failure: AccessibilityFailure): String {
        val text =
            failure.text?.replace(Regex("\\s+"), " ")?.let {
                if (it.length > TEXT_MAX) it.take(TEXT_MAX) + "..." else it
            }
        val first =
            "ACCESSIBILITY CHECK FAILED ${failure.check} | window ${failure.windowBounds}" +
                " | touch ${failure.touchBounds}" +
                " | role ${failure.role ?: "none"} | id ${failure.id ?: "none"} | text ${text ?: "none"}"
        val detail =
            if (failure.detail.length > DETAIL_MAX) {
                failure.detail.take(DETAIL_MAX) +
                    "\n[detail clipped at $DETAIL_MAX of ${failure.detail.length} characters]"
            } else {
                failure.detail
            }
        return "$first\n$detail"
    }
}
