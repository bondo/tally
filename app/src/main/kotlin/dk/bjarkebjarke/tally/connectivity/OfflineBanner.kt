package dk.bjarkebjarke.tally.connectivity

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag

const val OFFLINE_BANNER_TAG = "offline_banner"

/** Stub for the failing-test commit (M2-35): the real one follows. */
@Composable
fun OfflineBanner(modifier: Modifier = Modifier) {
    Box(modifier.testTag("stub"))
}
