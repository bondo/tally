package dk.bjarkebjarke.tally.changelog

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import dk.bjarkebjarke.tally.openlist.LostElsewhere
import java.time.LocalDate
import java.time.ZoneId

@Composable
internal fun ChangeLogRoute(
    model: ChangeLogViewModel,
    listId: String,
    listName: String,
    names: Map<String, String>,
    elsewhere: LostElsewhere,
    onBack: () -> Unit,
    listGone: Boolean,
    changingConfigurations: () -> Boolean,
) {
    SideEffect(listId, elsewhere, listGone, changingConfigurations) {}
    val zone = ZoneId.systemDefault()
    ChangeLogScreen(model.uiState.value, listName, names, zone, LocalDate.now(zone), model.heard, onBack, {}, {}, {})
}
