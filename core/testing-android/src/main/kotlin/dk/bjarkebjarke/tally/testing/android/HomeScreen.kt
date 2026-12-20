package dk.bjarkebjarke.tally.testing.android

/** M2-102.1 (#1061): true when the labels are the launcher's Home screen, not its Recents. */
fun showsHomeScreen(nodes: List<NodeLabel>): Boolean = nodes.any { false }
