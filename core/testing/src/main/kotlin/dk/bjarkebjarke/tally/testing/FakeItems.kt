package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.Items
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.TallyList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** [Items] over memory for [uid]. */
class FakeItems(
    val uid: String,
) : Items {
    private val lists = mutableMapOf<String, TallyList>()

    /** A list as the server holds it, for a test's starting state. */
    fun seed(list: TallyList) {
        lists[list.id] = list
    }

    override fun open(listId: String): Flow<OpenList> =
        flowOf(lists[listId]?.let { OpenList.Open(it, emptyList()) } ?: OpenList.AccessLost)

    override suspend fun add(
        listId: String,
        fields: ItemFields,
    ): ItemAdd = ItemAdd.Failed

    override suspend fun save(
        listId: String,
        itemId: String,
        fields: ItemFields,
        have: Boolean,
    ): ItemSave = ItemSave.Failed
}
