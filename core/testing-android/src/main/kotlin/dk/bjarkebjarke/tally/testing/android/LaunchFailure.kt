package dk.bjarkebjarke.tally.testing.android

/** What has the screen: the resumed activity and the focused window. */
fun summarizeFront(
    activities: String,
    windows: String,
): String = activities + windows

/** What the device held when the launch failed. */
data class LaunchState(
    val front: String,
    val pid: String?,
    val tasks: String,
    val log: String,
    val screen: String,
)

/** The message of a launch that did not reach the front. */
fun launchFailureMessage(
    pkg: String,
    waitedMs: Long,
    state: LaunchState,
): String = "$pkg $waitedMs ${state.front}"
