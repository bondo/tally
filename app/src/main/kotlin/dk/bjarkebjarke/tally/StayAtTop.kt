package dk.bjarkebjarke.tally

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot

/**
 * A lazy list keeps its first row in place, so a row that becomes the [first] one is above the screen. A [list] at its
 * top stays there; one scrolled down keeps its place (L-02 and E-04 of issue #1207).
 */
@Composable
internal fun StayAtTop(
    list: LazyListState,
    first: Any?,
) {
    var had by remember { mutableStateOf(first) }
    if (first != had) {
        had = first
        if (Snapshot.withoutReadObservation { !list.canScrollBackward }) list.requestScrollToItem(0)
    }
}
