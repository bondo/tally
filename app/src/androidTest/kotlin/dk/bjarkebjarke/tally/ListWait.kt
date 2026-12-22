package dk.bjarkebjarke.tally

import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import org.json.JSONObject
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
): String {
    var id: String? = null
    var polls = 0
    var slowestMs = 0L
    await(
        "the list \"$name\" on the server",
        timeoutMs,
        // scripts/failing_tests.py keeps the first lines of a failure, 300 characters each: one fact per line.
        seen = { "polls: $polls, slowest $slowestMs ms\n${writesSeen()}\n${listsSeen()}" },
    ) {
        val start = System.currentTimeMillis()
        id = AdminReads.listId(name)
        polls++
        slowestMs = maxOf(slowestMs, System.currentTimeMillis() - start)
        id != null
    }
    return checkNotNull(id)
}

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

private fun listsSeen(): String =
    runCatching {
        val lists =
            AdminReads.ids("lists").map { id ->
                val fields = AdminReads.get("lists/$id").optJSONObject("fields")
                val name = fields?.optJSONObject("name")?.optString("stringValue")
                "$name" + if (fields.isDeleting()) " (deleting)" else ""
            }
        "the emulator's lists (${lists.size}): ${lists.joinToString("; ")}"
    }.getOrElse { "the emulator's lists: not read ($it)" }

private fun JSONObject?.isDeleting() = this?.optJSONObject("deleting")?.optBoolean("booleanValue") == true

private const val ASK_SECONDS = 2L
