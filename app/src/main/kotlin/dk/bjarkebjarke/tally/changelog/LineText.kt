package dk.bjarkebjarke.tally.changelog

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.domain.list.ItemValues
import dk.bjarkebjarke.tally.domain.list.LineWhat
import dk.bjarkebjarke.tally.domain.list.LogLine
import dk.bjarkebjarke.tally.domain.list.StepMark
import dk.bjarkebjarke.tally.domain.list.Who
import dk.bjarkebjarke.tally.domain.list.YearChange
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One line of the log: what was done, the years under it, its time (null: not sent) and its Undo or Redo mark. */
internal data class LineText(
    val what: String,
    val details: List<String> = emptyList(),
    val time: String? = null,
    val mark: String? = null,
)

/** One line's three strings; [named] takes the member's name before what the others take. */
internal class Voices(
    val you: Int,
    val named: Int,
    val nobody: Int,
)

/** The string for [who], with a member's name; one whose name the caller does not have is not named. */
internal fun Voices.of(
    who: Who,
    names: Map<String, String>,
): Pair<Int, String?> {
    val name = (who as? Who.Member)?.let { names[it.uid] }
    return when {
        who == Who.Me -> you to null
        name != null -> named to name
        else -> nobody to null
    }
}

@Composable
@ReadOnlyComposable
internal fun Voices.say(
    who: Who,
    names: Map<String, String>,
    vararg args: Any,
): String {
    val (id, name) = of(who, names)
    return if (name == null) stringResource(id, *args) else stringResource(id, name, *args)
}

private val ADDED = Voices(R.string.log_added_you, R.string.log_added_named, R.string.log_added_nobody)
private val PUT_BACK = Voices(R.string.log_put_back_you, R.string.log_put_back_named, R.string.log_put_back_nobody)
private val REMOVED = Voices(R.string.log_removed_you, R.string.log_removed_named, R.string.log_removed_nobody)
private val TICKED = Voices(R.string.log_ticked_you, R.string.log_ticked_named, R.string.log_ticked_nobody)
private val UNTICKED = Voices(R.string.log_unticked_you, R.string.log_unticked_named, R.string.log_unticked_nobody)
private val RENAMED = Voices(R.string.log_renamed_you, R.string.log_renamed_named, R.string.log_renamed_nobody)
private val CHANGED = Voices(R.string.log_changed_you, R.string.log_changed_named, R.string.log_changed_nobody)
private val SOMETHING =
    Voices(
        R.string.log_changed_something_you,
        R.string.log_changed_something_named,
        R.string.log_changed_something_nobody,
    )
private val LIST_RENAMED =
    Voices(R.string.log_list_renamed_you, R.string.log_list_renamed_named, R.string.log_list_renamed_nobody)

/** The texts of [line]; [names] holds the members' names by uid, and the time is that of [zone]. */
@Composable
@ReadOnlyComposable
internal fun lineText(
    who: Who,
    line: LogLine,
    names: Map<String, String>,
    zone: ZoneId,
) = LineText(
    what = said(who, line.what, names),
    details = details(line.what),
    time = line.at?.let { timeOf(it, zone) },
    mark =
        line.mark?.let {
            stringResource(if (it == StepMark.Undo) R.string.log_with_undo else R.string.log_with_redo)
        },
)

@Composable
@ReadOnlyComposable
private fun said(
    who: Who,
    what: LineWhat,
    names: Map<String, String>,
): String =
    when (what) {
        is LineWhat.Added -> ADDED.say(who, names, what.item.fields.name)
        is LineWhat.PutBack -> PUT_BACK.say(who, names, what.item.fields.name)
        is LineWhat.Removed -> REMOVED.say(who, names, what.name)
        is LineWhat.Checked -> (if (what.have) TICKED else UNTICKED).say(who, names, what.name)
        is LineWhat.Renamed -> RENAMED.say(who, names, what.from, what.to)
        is LineWhat.Changed -> what.name?.let { CHANGED.say(who, names, it) } ?: SOMETHING.say(who, names)
        is LineWhat.ListRenamed -> LIST_RENAMED.say(who, names, what.from, what.to)
    }

/** What stands under a line: the years of an added item and "Ticked", or what happened to each year. */
@Composable
@ReadOnlyComposable
internal fun details(what: LineWhat): List<String> =
    when (what) {
        is LineWhat.Added -> added(what.item)
        is LineWhat.Renamed -> changedYears(what.releaseYear, what.reReleaseYear)
        is LineWhat.Changed -> changedYears(what.releaseYear, what.reReleaseYear)
        is LineWhat.PutBack, is LineWhat.Removed, is LineWhat.Checked, is LineWhat.ListRenamed -> emptyList()
    }

@Composable
@ReadOnlyComposable
private fun added(item: ItemValues): List<String> =
    listOfNotNull(
        item.fields.releaseYear?.let { stringResource(R.string.log_release_year, it.toString()) },
        item.fields.reReleaseYear?.let { stringResource(R.string.open_list_re_released, it.toString()) },
        if (item.have) stringResource(R.string.log_item_ticked) else null,
    )

/** The strings for one year: changed, set where there was none, and taken away. */
private val RELEASE =
    Triple(R.string.log_release_year_changed, R.string.log_release_year_set, R.string.log_release_year_removed)
private val RE_RELEASE =
    Triple(
        R.string.log_re_release_year_changed,
        R.string.log_re_release_year_set,
        R.string.log_re_release_year_removed,
    )

@Composable
@ReadOnlyComposable
private fun changedYears(
    release: YearChange?,
    reRelease: YearChange?,
): List<String> = listOfNotNull(release?.let { year(it, RELEASE) }, reRelease?.let { year(it, RE_RELEASE) })

@Composable
@ReadOnlyComposable
private fun year(
    change: YearChange,
    texts: Triple<Int, Int, Int>,
): String? {
    val (from, to) = change
    return when {
        from != null && to != null -> stringResource(texts.first, from.toString(), to.toString())
        to != null -> stringResource(texts.second, to.toString())
        from != null -> stringResource(texts.third, from.toString())
        else -> null
    }
}

/** The language of the texts on screen, with its region: Android puts the one it chose first; else English. */
@Composable
@ReadOnlyComposable
internal fun textLocale(): Locale =
    LocalConfiguration.current.locales[0].takeIf { it.language in setOf("da", "en") } ?: Locale.ENGLISH

/** A time of day in the app's language, 12 or 24 hours as the phone is set. */
@Composable
@ReadOnlyComposable
internal fun timeOf(
    at: Instant,
    zone: ZoneId,
): String {
    val locale = textLocale()
    val skeleton = if (DateFormat.is24HourFormat(LocalContext.current)) "Hm" else "hm"
    val pattern = DateFormat.getBestDateTimePattern(locale, skeleton)
    return DateTimeFormatter.ofPattern(pattern, locale).format(at.atZone(zone))
}
