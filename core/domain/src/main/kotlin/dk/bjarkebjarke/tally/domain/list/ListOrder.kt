package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.CatalogKey
import java.text.Normalizer
import java.time.Instant
import java.util.Locale

/** Progress from the items themselves (the open list). */
fun progress(items: List<ListItem>): Progress = Progress(items.count { it.have }, items.size)

/** Progress from the stored counters (the overview, no item reads: M2.md L2). */
fun progress(list: TallyList): Progress = Progress(list.haveCount, list.itemCount)

/** What the open list shows (OQ-8, ITEM-05.6): every item, only the unchecked or only the checked ones. */
enum class ItemFilter { ALL, MISSING, HAVE }

/** Exactly the items [filter] lets through, in the order given. */
fun filterItems(
    items: List<ListItem>,
    filter: ItemFilter,
): List<ListItem> =
    when (filter) {
        ItemFilter.ALL -> items
        ItemFilter.MISSING -> items.filter { !it.have }
        ItemFilter.HAVE -> items.filter { it.have }
    }

private val MARKS = Regex("\\p{M}+")

private val DIGITS = '0'.code..'9'.code

// Code points above the Unicode range: after every real character, so no literal character can tie with them.
private const val AE_WEIGHT = 0x110000
private const val OE_WEIGHT = 0x110001
private const val AA_WEIGHT = 0x110002

// Latin letters with no canonical decomposition, folded to their base letters (R1-03).
private val BASE_LETTERS = mapOf('đ' to "d", 'ł' to "l", 'ħ' to "h", 'ß' to "ss", 'œ' to "oe", 'þ' to "th")

/**
 * First-level sort key of a name (M2.md L12): the [CatalogKey] folding (case, NFC, spacing), then æ, ø and å weigh
 * more than any real character (in that order), accents on other letters are dropped, and đ, ł, ħ, ß, œ and þ count as
 * their base letters; a run of the digits 0 to 9 counts as one number. Fixed and locale independent; compared with
 * [KEY_ORDER].
 */
internal fun nameSortKey(name: String): List<Int> {
    val folded = runCatching { CatalogKey.of(name).value }.getOrElse { name.lowercase(Locale.ROOT) }
    val key = ArrayList<Int>(folded.length)
    for (ch in folded) {
        when (ch) {
            'æ' -> {
                key.add(AE_WEIGHT)
            }

            'ø' -> {
                key.add(OE_WEIGHT)
            }

            'å' -> {
                key.add(AA_WEIGHT)
            }

            else -> {
                val base =
                    BASE_LETTERS[ch] ?: Normalizer.normalize(ch.toString(), Normalizer.Form.NFD).replace(MARKS, "")
                base.codePoints().forEach { key.add(it) }
            }
        }
    }
    return numbersByValue(key)
}

/**
 * Writes each run of digits as '0' (so a number stands where its digits stood), the count of digits after the leading
 * zeros, then those digits: a longer number is a larger one, at any length.
 */
private fun numbersByValue(key: List<Int>): List<Int> {
    val result = ArrayList<Int>(key.size)
    var start = 0
    while (start < key.size) {
        if (key[start] in DIGITS) {
            var end = start + 1
            while (end < key.size && key[end] in DIGITS) end++
            val digits = key.subList(start, end).dropWhile { it == '0'.code }
            result.add('0'.code)
            result.add(digits.size)
            result.addAll(digits)
            start = end
        } else {
            result.add(key[start])
            start++
        }
    }
    return result
}

private val KEY_ORDER =
    Comparator<List<Int>> { a, b ->
        val common = minOf(a.size, b.size)
        var result = 0
        var i = 0
        while (result == 0 && i < common) {
            result = a[i].compareTo(b[i])
            i++
        }
        if (result == 0) a.size.compareTo(b.size) else result
    }

private data class Keyed(
    val item: ListItem,
    val name: List<Int>,
)

private val byNameThenAdded =
    Comparator<Keyed> { x, y -> KEY_ORDER.compare(x.name, y.name) }
        .thenComparing({ it.item.createdAt }, Comparator.naturalOrder())
        .thenComparing({ it.item.id }, Comparator.naturalOrder())

private val byYearThenName =
    compareBy<Keyed> { it.item.releaseYear ?: Int.MAX_VALUE }.then(byNameThenAdded)

/**
 * ITEM-05 order: plain by name; collection by release year (none last), then name; ties oldest first, then id.
 * Each name's sort key is computed once per call, not once per comparison.
 */
fun sortItems(
    kind: ListKind,
    items: List<ListItem>,
): List<ListItem> = sortItems(kind, items, ::nameSortKey)

/** [sortItems] with each name's key from [key], which gives what [nameSortKey] does. */
internal fun sortItems(
    kind: ListKind,
    items: List<ListItem>,
    key: (String) -> List<Int>,
): List<ListItem> {
    val keyed = items.map { Keyed(it, key(it.name)) }
    val order = if (kind == ListKind.PLAIN) byNameThenAdded else byYearThenName
    return keyed.sortedWith(order).map { it.item }
}

/**
 * The quiet "Already in this list" hint (OQ-11): same [CatalogKey] as another item; [ignoreId] is the item being
 * edited.
 */
fun hasDuplicateName(
    name: String,
    items: List<ListItem>,
    ignoreId: String? = null,
): Boolean {
    val key = runCatching { CatalogKey.of(name) }.getOrNull() ?: return false
    return items.any { it.id != ignoreId && runCatching { CatalogKey.of(it.name) }.getOrNull() == key }
}

/**
 * LIST-01 order. [ListSort.LAST_OPENED] (default, OQ-35): most recently used first, where "used" is the last time I
 * opened the list on this device ([lastOpened]), else `updatedAt`. [ListSort.NAME]: by name with the item-name rule
 * (OQ-33: case ignored, æ, ø and å after z), so opened times do not matter. Lists being deleted are hidden. Ties by id.
 */
fun overviewOrder(
    lists: List<TallyList>,
    lastOpened: Map<String, Instant>,
    sort: ListSort = ListSort.LAST_OPENED,
): List<TallyList> {
    val visible = lists.filter { !it.deleting }
    return when (sort) {
        ListSort.LAST_OPENED -> {
            visible.sortedWith(compareByDescending<TallyList> { lastOpened[it.id] ?: it.updatedAt }.thenBy { it.id })
        }

        ListSort.NAME -> {
            visible
                .map { it to nameSortKey(it.name) }
                .sortedWith(
                    Comparator<Pair<TallyList, List<Int>>> { a, b -> KEY_ORDER.compare(a.second, b.second) }
                        .thenComparing({ it.first.id }, Comparator.naturalOrder()),
                ).map { it.first }
        }
    }
}
