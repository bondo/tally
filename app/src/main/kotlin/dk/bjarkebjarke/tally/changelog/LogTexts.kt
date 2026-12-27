package dk.bjarkebjarke.tally.changelog

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import dk.bjarkebjarke.tally.domain.list.LogLine
import dk.bjarkebjarke.tally.domain.list.Who
import java.time.ZoneId

/** One line of the log: what was done, the years under it, its time (null: not sent) and its Undo or Redo mark. */
internal data class LineText(
    val what: String,
    val details: List<String> = emptyList(),
    val time: String? = null,
    val mark: String? = null,
)

@Composable
internal fun lineText(
    who: Who,
    line: LogLine,
    names: Map<String, String>,
    zone: ZoneId,
): LineText = remember { LineText("${listOf(who, line, names, zone).size}") }

/** One line's three strings; [named] takes the member's name before what the others take. */
internal class Voices(
    val you: Int,
    val named: Int,
    val nobody: Int,
)
