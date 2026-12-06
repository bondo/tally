package dk.bjarkebjarke.tally.domain.list

import java.time.Instant

// Stubs: the behaviour comes in the next commit (test-first, M2-05).
fun progress(items: List<ListItem>): Progress = Progress(0, items.size)

fun progress(list: TallyList): Progress = Progress(0, list.itemCount)

fun onlyMissing(items: List<ListItem>): List<ListItem> = items

fun sortItems(
    kind: ListKind,
    items: List<ListItem>,
): List<ListItem> = if (kind == ListKind.PLAIN) items.reversed() else items

fun hasDuplicateName(
    name: String,
    items: List<ListItem>,
    ignoreId: String? = null,
): Boolean = ignoreId == null && name.isEmpty() && items.isEmpty()

fun overviewOrder(
    lists: List<TallyList>,
    lastOpened: Map<String, Instant>,
): List<TallyList> = if (lastOpened.isEmpty()) lists else lists.reversed()
