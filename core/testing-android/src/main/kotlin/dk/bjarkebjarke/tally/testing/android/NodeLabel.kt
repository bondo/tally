package dk.bjarkebjarke.tally.testing.android

/** #1061: what one node of the screen shows, for a failure message. */
data class NodeLabel(
    val description: String?,
    val text: String?,
)

private const val ELLIPSIS = "…"

/**
 * The labels a screen shows, for a failure message that survives `scripts/failing_tests.py` (it keeps 300 characters
 * a line): each distinct non-blank description or text once, in screen order, joined by "; ", cut at [max] characters.
 */
fun summarizeLabels(
    nodes: List<NodeLabel>,
    max: Int,
): String {
    val labels =
        nodes
            .flatMap { listOf(it.description, it.text) }
            .mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }
            .distinct()
    if (labels.isEmpty()) return "no labelled nodes"
    val joined = labels.joinToString("; ")
    return if (joined.length <= max) joined else joined.take(max - ELLIPSIS.length) + ELLIPSIS
}
