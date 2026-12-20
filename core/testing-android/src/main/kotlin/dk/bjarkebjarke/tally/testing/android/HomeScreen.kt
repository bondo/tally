package dk.bjarkebjarke.tally.testing.android

private const val PREDICTED_APP = "Predicted app"

/**
 * M2-102.1 (#1061): true when the labels are the launcher's Home screen, not its Recents. Home carries the app's label
 * twice (its icon and the "Predicted app: <label>" suggestion), so a lookup of the label alone finds "the card" there.
 */
fun showsHomeScreen(nodes: List<NodeLabel>): Boolean =
    nodes.any { node -> listOf(node.description, node.text).any { it?.startsWith(PREDICTED_APP) == true } }
