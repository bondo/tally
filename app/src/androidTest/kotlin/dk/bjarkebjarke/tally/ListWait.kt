package dk.bjarkebjarke.tally

import androidx.compose.ui.test.junit4.ComposeTestRule

/** The id of the server's list named [name], once the emulator holds one. */
fun ComposeTestRule.awaitListId(
    name: String,
    timeoutMs: Long,
): String {
    waitUntil(timeoutMs) { AdminReads.listId(name) != null }
    return checkNotNull(AdminReads.listId(name))
}
