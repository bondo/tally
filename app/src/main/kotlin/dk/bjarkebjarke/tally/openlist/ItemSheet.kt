package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

/** Stub: the shared item sheet lands in the next commit (bug #958). */
@Composable
internal fun ItemSheet(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    remember(title, onDismiss) {} // stub: nothing dismisses yet
    Column(content = content)
}
