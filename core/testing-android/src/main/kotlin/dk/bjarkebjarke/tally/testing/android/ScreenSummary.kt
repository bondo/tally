package dk.bjarkebjarke.tally.testing.android

/**
 * What is on top, for a failure message: the foreground package, then the labels it shows. [labelsOf] reads the nodes
 * of one package (#1061: short, because `scripts/failing_tests.py` keeps 300 characters of a line).
 */
fun summarizeScreen(
    foreground: String?,
    labelsOf: (String) -> List<NodeLabel>,
    max: Int,
): String {
    val pkg = requireNotNull(foreground) { "applicationPackage cannot be null" }
    return "$pkg: " + summarizeLabels(labelsOf(pkg), max)
}
