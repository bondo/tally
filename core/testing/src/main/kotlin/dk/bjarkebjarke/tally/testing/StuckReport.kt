package dk.bjarkebjarke.tally.testing

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeout

/** M2-360: not built yet, says nothing. */
fun stuckReport(
    netstat: String,
    threads: List<Pair<String, Array<StackTraceElement>>>,
): String = "".takeIf { netstat.isNotEmpty() || threads.isNotEmpty() }.orEmpty()

/** M2-360: not built yet, today's bare timeout. */
suspend fun <T> endStep(
    step: String,
    millis: Long,
    report: () -> String,
    work: suspend () -> T,
): T {
    check(step.isNotEmpty()) { report() }
    return withTimeout(millis) { CoroutineScope(SupervisorJob()).async { work() }.await() }
}
