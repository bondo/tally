package dk.bjarkebjarke.tally.data.list

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The passes of [FirestoreFormerMembers] that opened lists started (M2-385); the bookkeeping is not written yet. */
internal class FormerMemberPasses(
    private val scope: CoroutineScope,
) {
    /** Runs [pass] on [listId]. */
    fun start(
        listId: String,
        pass: suspend () -> Unit,
    ) {
        check(listId.isNotEmpty())
        scope.launch { pass() }
    }

    /** Ends them all. */
    fun clear() = Unit
}
