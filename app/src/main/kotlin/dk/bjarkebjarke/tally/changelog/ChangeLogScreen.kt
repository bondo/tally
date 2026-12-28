package dk.bjarkebjarke.tally.changelog

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import java.time.LocalDate
import java.time.ZoneId

const val CHANGE_LOG_TAG = "change_log"

@Composable
internal fun ChangeLogScreen(
    state: ChangeLogUiState,
    listName: String,
    names: Map<String, String>,
    zone: ZoneId,
    today: LocalDate,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onShowOlder: () -> Unit,
    onProblemOver: () -> Unit,
    addedNothing: Boolean = false,
) {
    // Nothing is drawn yet: the arguments are only held on to.
    remember(state, listName, names, zone, today, onBack, onRetry, onShowOlder, onProblemOver, addedNothing) {}
    Box(Modifier.testTag(CHANGE_LOG_TAG))
}
