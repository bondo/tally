package dk.bjarkebjarke.tally

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect

/** Says that a Lists screen shows while this is on screen (M3-24.6). */
@Composable
internal fun ReportShown(report: (Boolean) -> Unit) {
    DisposableEffect(report) {
        report(true)
        onDispose { report(false) }
    }
}
