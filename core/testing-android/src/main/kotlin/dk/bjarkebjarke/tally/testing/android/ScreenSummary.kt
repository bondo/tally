package dk.bjarkebjarke.tally.testing.android

/**
 * What is on top, for a failure message: the foreground package, then the labels it shows. [labelsOf] reads the nodes
 * of one package (#1061: short, because `scripts/failing_tests.py` keeps 300 characters of a line).
 * M2-402 (#1889): [foreground] is null while the active window gives no
 * accessibility root, also when it has the focus. A message is built from this, so it must not
 * throw: that would hide the failure it is to tell of.
 */
fun summarizeScreen(
    foreground: String?,
    labelsOf: (String) -> List<NodeLabel>,
    max: Int,
): String {
    if (foreground == null) return "no foreground package (no accessibility root)"
    val labels =
        runCatching { summarizeLabels(labelsOf(foreground), max) }
            .getOrElse { "labels not read (${it.javaClass.simpleName}: ${it.message})".take(max) }
    return "$foreground: $labels"
}
