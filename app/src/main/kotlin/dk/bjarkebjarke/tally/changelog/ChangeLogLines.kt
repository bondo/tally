package dk.bjarkebjarke.tally.changelog

import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dk.bjarkebjarke.tally.domain.list.LogText
import java.time.LocalDate
import java.time.ZoneId

@Composable
internal fun ChangeLogLines(
    text: LogText,
    listName: String,
    names: Map<String, String>,
    zone: ZoneId,
    today: LocalDate,
    onShowOlder: () -> Unit,
    modifier: Modifier = Modifier,
    older: OlderButton = OlderButton.On,
) {
    Text(listOf(text, listName, names, zone, today, older).toString(), modifier.clickable(onClick = onShowOlder))
}
