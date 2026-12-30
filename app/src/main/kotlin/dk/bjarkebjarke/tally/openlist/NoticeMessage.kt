package dk.bjarkebjarke.tally.openlist

import android.icu.text.BreakIterator
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.Constraints
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import androidx.compose.material3.R as MaterialR

private const val MAX_LINES = 3

/** The fewest characters a cut name keeps, so that it still tells which one it is (M3-25.5). */
private const val SHORTEST = 6

private val Mark = Regex("\u0000(\\d+)\u0000")

internal fun nameMark(index: Int) = "\u0000$index\u0000"

/** A message of [template], where [nameMark] stands for each of [names]: the parts that may be shortened. */
internal data class NoticeMessage(
    val template: String,
    val names: List<String>,
) {
    fun text(shown: List<String> = names): String = Mark.replace(template) { shown[it.groupValues[1].toInt()] }
}

internal class NoticeVisuals(
    val notice: NoticeMessage,
    override val actionLabel: String?,
    override val withDismissAction: Boolean,
    override val duration: SnackbarDuration,
) : SnackbarVisuals {
    override val message = notice.text()
}

/** The characters of [this] as they are seen, so that an emoji of several code points counts as one. */
private fun String.graphemes(): List<String> {
    val breaks = BreakIterator.getCharacterInstance().also { it.setText(this) }
    return generateSequence(breaks.first()) { breaks.next().takeIf { next -> next != BreakIterator.DONE } }
        .zipWithNext { from, to -> substring(from, to) }
        .toList()
}

/**
 * [names], each cut in the middle to the same number of characters, the most for which [fits] and never below
 * [SHORTEST]. They stay whole when they fit as they are. When not even the shortest fit, they are cut to that, and the
 * message takes the lines it needs: the app's own words are never cut.
 */
internal fun shortenedNames(
    names: List<String>,
    fits: (List<String>) -> Boolean,
): List<String> {
    val parts = names.map { it.graphemes() }

    fun cut(keep: Int) =
        parts.mapIndexed { i, part ->
            if (part.size <= keep) {
                names[i]
            } else {
                val start = part.take(keep - keep / 2).joinToString("").trimEnd()
                start + "…" + part.takeLast(keep / 2).joinToString("").trimStart()
            }
        }
    if (fits(names)) return names
    var low = SHORTEST
    var high = parts.maxOfOrNull { it.size } ?: SHORTEST
    while (high - low > 1) {
        val middle = (low + high) / 2
        if (fits(cut(middle))) low = middle else high = middle
    }
    return cut(low)
}

/**
 * A [SnackbarHost] whose messages with a name are shortened to three lines (M2-388), or take more where the name would
 * no longer tell which it is (M3-25.5), and a skipped line below (M3-28).
 */
@Composable
internal fun NoticeSnackbarHost(state: SnackbarHostState) {
    SnackbarHost(state) { data ->
        val notice = (data.visuals as? NoticeVisuals)?.notice
        if (notice == null || notice.names.isEmpty()) Snackbar(data) else NamedSnackbar(data, notice)
    }
}

/** `Snackbar(data)` of Material 3, which takes its message as a string only, with [ShortenedText] in its place. */
@OptIn(ExperimentalMaterial3Api::class) // TooltipBox, as in Material's own
@Composable
private fun NamedSnackbar(
    data: SnackbarData,
    notice: NoticeMessage,
) {
    val action: (@Composable () -> Unit)? =
        data.visuals.actionLabel?.let { label ->
            {
                TextButton(
                    onClick = data::performAction,
                    colors = ButtonDefaults.textButtonColors(contentColor = SnackbarDefaults.actionColor),
                ) { Text(label) }
            }
        }
    val dismiss: (@Composable () -> Unit)? =
        if (!data.visuals.withDismissAction) {
            null
        } else {
            {
                val label = stringResource(MaterialR.string.m3c_snackbar_dismiss)
                TooltipBox(
                    TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
                    tooltip = { PlainTooltip { Text(label) } },
                    state = rememberTooltipState(),
                ) {
                    IconButton(onClick = data::dismiss) { Icon(painterResource(R.drawable.ic_close), label) }
                }
            }
        }
    Snackbar(Modifier.padding(Spacing.m), action = action, dismissAction = dismiss) { ShortenedText(notice) }
}

/** Compose cuts a text in the middle on one line only, so this measures it. TalkBack reads the names in full. */
@Composable
private fun ShortenedText(notice: NoticeMessage) {
    BoxWithConstraints {
        val measurer = rememberTextMeasurer()
        val style = LocalTextStyle.current
        val width = Constraints(maxWidth = constraints.maxWidth)
        val shown =
            remember(notice, measurer, style, width) {
                // A line of its own below (M3-28) has no name and comes on top of the three.
                val named = notice.copy(template = notice.template.substringBefore('\n'))
                val fits = { names: List<String> ->
                    measurer.measure(named.text(names), style, constraints = width).lineCount <= MAX_LINES
                }
                notice.text(shortenedNames(notice.names, fits))
            }
        val full = notice.text()
        Text(shown, if (shown == full) Modifier else Modifier.semantics { contentDescription = full })
    }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun ShortenedTextPreview() {
    TallyTheme {
        Surface {
            val template = stringResource(R.string.open_list_item_removed, nameMark(0))
            Snackbar {
                ShortenedText(
                    NoticeMessage(template, listOf("Havemøbler og hynder ".repeat(MAX_LINES * MAX_LINES))),
                )
            }
        }
    }
}
