package dk.bjarkebjarke.tally.changelog

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dk.bjarkebjarke.tally.openlist.LostElsewhere
import dk.bjarkebjarke.tally.rememberConfigurationChange
import java.time.LocalDate
import java.time.ZoneId

/**
 * The log of changes of [listId] on [model] (LIST-08): open while the route is, with the phone's zone. A list that the
 * log's own read finds lost is told of as the open list does it ([elsewhere]: the message shows once) and left through
 * [onBack], as the arrow is. One that the open list finds gone ([listGone]) is only left: that model says what there is
 * to say, which for a new list the server refused is not that it is gone (SYNC-02.6). A configuration change recreates
 * the route over the same model: the log stays as it is. [names] holds the members' names by uid.
 */
@Composable
internal fun ChangeLogRoute(
    model: ChangeLogViewModel,
    listId: String,
    listName: String,
    names: Map<String, String>,
    elsewhere: LostElsewhere,
    onBack: () -> Unit,
    listGone: Boolean,
    changingConfigurations: () -> Boolean = rememberConfigurationChange(),
) {
    val state by model.uiState.collectAsStateWithLifecycle()
    val zone = remember { ZoneId.systemDefault() }
    val changing by rememberUpdatedState(changingConfigurations)
    DisposableEffect(model, listId) {
        model.open(listId, zone)
        onDispose { if (!changing()) model.close() }
    }
    val lost = state == ChangeLogUiState.ListLost
    if (listGone || lost) {
        // Telling and leaving twice is harmless.
        SideEffect {
            if (!listGone) elsewhere.lost(listId)
            onBack()
        }
    }
    ChangeLogScreen(
        state,
        listName,
        names,
        zone,
        LocalDate.now(zone),
        model.heard,
        onBack = onBack,
        onRetry = model::retry,
        onShowOlder = model::showOlder,
        onProblemOver = model::problemShown,
        onFocus = model::focusShown,
    )
}
