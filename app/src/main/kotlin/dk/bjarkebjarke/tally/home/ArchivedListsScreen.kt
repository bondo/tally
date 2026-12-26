package dk.bjarkebjarke.tally.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import dk.bjarkebjarke.tally.domain.list.ListRow

const val ARCHIVED_TAG = "archived_lists"

/** The archived lists (LIST-06.2). */
@Composable
fun ArchivedListsScreen(
    rows: List<ListRow>,
    onBack: () -> Unit,
    onOpenList: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier.testTag(ARCHIVED_TAG).clickable {
            onBack()
            rows.forEach { onOpenList(it.id) }
        },
    )
}
