package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.CatalogKey
import java.text.Normalizer
import java.time.Instant
import java.util.Locale

/** Progress from the items themselves (the open list). */
fun progress(items: List<ListItem>): Progress = Progress(items.count { it.have }, items.size)

/** Progress from the stored counters (the overview, no item reads: M2.md L2). */
fun progress(list: TallyList): Progress = Progress(list.haveCount, list.itemCount)

/** "Show only missing" (OQ-8): exactly the unchecked items, in the order given. */
fun onlyMissing(items: List<ListItem>): List<ListItem> = items.filter { !it.have }

private val MARKS = Regex("\\p{M}+")

/**
 * First-level sort key of a name (M2.md L12): the [CatalogKey] folding (case, NFC, spacing), then æ, ø and å are mapped
 * to the three code points after z, and accents on every other letter are dropped. Fixed and locale independent.
 */
internal fun nameSortKey(name: String): String {
    val folded = runCatching { CatalogKey.of(name).value }.getOrElse { name.lowercase(Locale.ROOT) }
    val sb = StringBuilder()
    for (ch in folded) {
        when (ch) {
            'æ' -> {
                sb.append('{')
            }

            'ø' -> {
                sb.append('|')
            }

            'å' -> {
                sb.append('}')
            }

            else -> {
                sb.append(
                    Normalizer.normalize(ch.toString(), Normalizer.Form.NFD).replace(MARKS, ""),
                )
            }
        }
    }
    return sb.toString()
}

private val byNameThenAdded =
    compareBy<ListItem> { nameSortKey(it.name) }
        .thenBy { it.createdAt }
        .thenBy { it.id }

private val byYearThenName =
    compareBy<ListItem> { it.releaseYear ?: Int.MAX_VALUE }
        .then(byNameThenAdded)

/** ITEM-05 order: plain by name; collection by release year (none last), then name; ties oldest first, then id. */
fun sortItems(
    kind: ListKind,
    items: List<ListItem>,
): List<ListItem> =
    when (kind) {
        ListKind.PLAIN -> items.sortedWith(byNameThenAdded)
        ListKind.COLLECTION -> items.sortedWith(byYearThenName)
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
 * LIST-01 order (OQ-35): most recently used first, where "used" is the last time I opened the list on this device
 * ([lastOpened]), else `updatedAt`. Lists being deleted are hidden. Ties by id.
 */
fun overviewOrder(
    lists: List<TallyList>,
    lastOpened: Map<String, Instant>,
): List<TallyList> =
    lists
        .filter { !it.deleting }
        .sortedWith(
            compareByDescending<TallyList> { lastOpened[it.id] ?: it.updatedAt }.thenBy { it.id },
        )
