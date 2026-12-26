package dk.bjarkebjarke.tally.data.account

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** What the name gate reads from the users doc. */
internal data class UsersDocName(
    val exists: Boolean,
    val named: Boolean,
)

/** How long the name step and a first save wait for an answer about the account. */
internal const val ASK_MS = 3_000L

internal suspend fun askWithinLimit(reload: suspend () -> Unit) = reload()

internal fun Flow<UsersDocName?>.nameSaved(
    askAgainMs: Long,
    stillSignedIn: suspend () -> Boolean,
): Flow<Boolean> = map { askAgainMs < 0 && stillSignedIn() }
