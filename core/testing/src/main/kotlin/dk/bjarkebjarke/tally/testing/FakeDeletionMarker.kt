package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.account.DeletionMarker

/** The app-private deletion marker in memory (M1-32.4); [steps] gets "saveMarker" and "deleteMarker". */
class FakeDeletionMarker(
    var saved: String? = null,
    var saveFails: Boolean = false,
    var deleteFails: Boolean = false,
    val steps: MutableList<String> = mutableListOf(),
) : DeletionMarker {
    override suspend fun uid() = saved

    /** A failed save keeps what was there. */
    override suspend fun save(uid: String): Boolean {
        steps += "saveMarker"
        if (!saveFails) saved = uid
        return !saveFails
    }

    /** A failed delete keeps the marker. */
    override suspend fun delete(): Boolean {
        steps += "deleteMarker"
        if (!deleteFails) saved = null
        return !deleteFails
    }
}
