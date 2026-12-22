package dk.bjarkebjarke.tally

import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * M2-125 (#1228): the id of the server's list named [name], once the emulator holds one. A timeout says what the wait
 * saw: the polls, what the app had sent, the lists the emulator holds and the screen. The cause of #1228 is open, so
 * the next red run has to show which of these it was: a write not yet sent, a write refused, or an emulator that
 * answered slowly.
 */
fun JourneySteps.awaitListId(
    name: String,
    timeoutMs: Long = JourneySteps.TIMEOUT_MS,
    read: (String) -> String? = AdminReads::listId,
): String {
    var id: String? = null
    var polls = 0
    var slowestMs = 0L
    var failed: Throwable? = null
    await(
        "the list \"$name\" on the server",
        timeoutMs,
        // scripts/failing_tests.py keeps the first lines of a failure, 300 characters each: one fact per line.
        seen = {
            val error = failed?.let { ", last failed read: $it" }.orEmpty()
            "polls: $polls, slowest $slowestMs ms$error\n${writesSeen()}\n${listsSeen(name)}"
        },
    ) {
        val start = System.currentTimeMillis()
        // A read that fails (no answer, an error answer) is a failed poll: thrown here it would end without a report.
        runCatching { read(name) }
            .onSuccess { id = it }
            .onFailure { if (it.isFailedRead()) failed = it else throw it }
        polls++
        slowestMs = maxOf(slowestMs, System.currentTimeMillis() - start)
        id != null
    }
    return checkNotNull(id)
}

/** A broken connection, or what the shared REST helper throws: no answer, or an error answer. */
private fun Throwable.isFailedRead() = this is IOException || this is AssertionError || this is IllegalStateException

/**
 * Whether the server has answered the app's writes (an answer may be a refusal, which undoes the write), and the claim
 * the rules check. Signed out, Firestore is not asked: an instance nothing has used yet is not on the emulator.
 */
private fun writesSeen(): String {
    val user = FirebaseAuth.getInstance().currentUser ?: return "writes: no signed-in user"
    val writes =
        runCatching {
            Tasks.await(FirebaseFirestore.getInstance().waitForPendingWrites(), ASK_SECONDS, TimeUnit.SECONDS)
        }.fold(
            onSuccess = { "all acknowledged" },
            onFailure = {
                if (it is TimeoutException) "not acknowledged in $ASK_SECONDS s" else "unknown ($it)"
            },
        )
    val claim =
        runCatching {
            Tasks.await(user.getIdToken(false), ASK_SECONDS, TimeUnit.SECONDS).claims["email_verified"].toString()
        }.getOrElse { "unknown ($it)" }
    return "writes: $writes; email_verified claim: $claim"
}

/** The list waited for comes first, so the report's line limit cannot cut it off. */
private fun listsSeen(name: String): String =
    runCatching {
        val lists =
            AdminReads.documents("lists").map {
                val fields = it.optJSONObject("fields")
                val listName = fields?.optJSONObject("name")?.optString("stringValue").orEmpty()
                listName to if (fields.isDeleting()) " (deleting)" else ""
            }
        val shown = lists.sortedBy { it.first != name }.joinToString("; ") { it.first + it.second }
        "the emulator's lists (${lists.size}): $shown"
    }.getOrElse { "the emulator's lists: not read ($it)" }

private fun JSONObject?.isDeleting() = this?.optJSONObject("deleting")?.optBoolean("booleanValue") == true

private const val ASK_SECONDS = 2L
