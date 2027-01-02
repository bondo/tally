package dk.bjarkebjarke.tally.data.list

import com.google.firebase.firestore.AggregateSource
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals

/**
 * The stored counts of [listId] are [counts] (`itemCount`, `haveCount`), and so is a recount of its items on the
 * server (`count()` aggregates, #207), read as the user signed in on [HouseholdsEmulatorTest.session].
 */
internal suspend fun HouseholdsEmulatorTest.assertCountsEqualARecount(
    listId: String,
    vararg counts: Long,
) {
    val all = session.firestore().collection("lists/$listId/items")
    val recount = listOf(all, all.whereEqualTo("have", true)).map { it.count().get(AggregateSource.SERVER).await() }
    val list = read("lists/$listId")
    assertEquals(counts.toList(), recount.map { it.count })
    assertEquals(counts.toList(), listOf(list["itemCount"], list["haveCount"]))
}

/** A REST string value. */
internal fun str(value: String): JSONObject = JSONObject().put("stringValue", value)

/** A REST integer value. */
internal fun int(value: Int): JSONObject = JSONObject().put("integerValue", "$value")

/** A REST write that sets only [fields] of the document at [path], creating it when it is not there. */
internal fun update(
    path: String,
    vararg fields: Pair<String, JSONObject>,
): JSONObject {
    val values = JSONObject()
    fields.forEach { (key, value) -> values.put(key, value) }
    val mask = JSONObject().put("fieldPaths", JSONArray(fields.map { it.first }))
    return JSONObject()
        .put("update", JSONObject().put("name", EmulatorRest.document(path)).put("fields", values))
        .put("updateMask", mask)
}

/** [itemId] in the phone's copy of the open list; null when the copy does not hold it. */
internal suspend fun FirestoreSession.cachedItem(
    listId: String,
    itemId: String,
): ListItem? = cached { items(listId).document(itemId) }?.let(::item)
