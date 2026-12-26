package dk.bjarkebjarke.tally.testing

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

/**
 * M2-360 (#1651): what a timed-out wait at a test's end says. The connections still waiting for an answer to their
 * connect (from [netstat], the output of `netstat -tn`), then a line per thread that is busy in Firestore or gRPC, a
 * client's shutdown first. `failing_tests.py` keeps the first lines only, so the order matters.
 */
fun stuckReport(
    netstat: String,
    threads: List<Pair<String, Array<StackTraceElement>>>,
): String {
    val busy =
        threads
            .filter { (_, stack) -> stack.any(::isSdk) && stack.none(::isIdleWorker) }
            .sortedByDescending { (_, stack) -> stack.any { it.methodName == SHUTDOWN && isSdk(it) } }
            .map { (name, stack) -> "$name: ${shortStack(stack)}" }
    return (listOf("connecting: ${connecting(netstat)}") + busy).joinToString("\n")
}

private fun connecting(netstat: String): String {
    val lines = netstat.lines().map { it.trim().split(SPACES) }
    // Without its header the output is an error, or nothing: not a list with no such connection.
    if (lines.none { it.first() == "Proto" }) return "netstat not read: ${netstat.lineSequence().first()}"
    val remote = lines.filter { it.last() == "SYN_SENT" }.map { it[it.lastIndex - 1] }
    return remote.joinToString().ifEmpty { "no TCP connection in SYN_SENT" }
}

private fun isSdk(frame: StackTraceElement) = SDK.any { frame.className.startsWith(it) }

/** A pool's thread that waits for its next task. */
private fun isIdleWorker(frame: StackTraceElement) =
    frame.className == "java.util.concurrent.ThreadPoolExecutor" && frame.methodName == "getTask"

/** The top frame, where the thread is, and the lowest of its SDK frames that say what it is doing there. */
private fun shortStack(stack: Array<StackTraceElement>): String =
    (listOf(stack.first()) + stack.filter(::isSdk).take(SDK_FRAMES))
        .distinct()
        .joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }

/**
 * [work] in a scope of its own, given up on after [millis] also when it cannot be cancelled: then an [AssertionError]
 * naming [step], with [report] made while the work still runs. A failure of [work] is thrown as it is.
 */
suspend fun <T> endStep(
    step: String,
    millis: Long,
    report: () -> String,
    work: suspend () -> T,
): T {
    val running = CoroutineScope(SupervisorJob()).async { work() }
    // The answer is boxed: work may answer null.
    val answer = withTimeoutOrNull(millis) { listOf(running.await()) }
    if (answer != null) return answer.single()
    val seen = runCatching(report).getOrElse { "no report: $it" }
    throw AssertionError("the end of the session: $step did not end in $millis ms\n$seen")
}

private val SDK = listOf("com.google.firebase.firestore.", "io.grpc.")
private val SPACES = Regex("\\s+")
private const val SDK_FRAMES = 3
private const val SHUTDOWN = "shutdown"
