package dk.bjarkebjarke.tally.data.trace

import androidx.tracing.Trace
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.util.concurrent.atomic.AtomicInteger

/**
 * Async trace sections for the startup measurement (M2-41, #713): a section may begin on one thread and end on another,
 * and sections of one name may overlap, so each carries a [cookie].
 */
interface SectionTracer {
    fun begin(
        name: String,
        cookie: Int,
    )

    fun end(
        name: String,
        cookie: Int,
    )
}

/** The system trace (Perfetto, `adb shell atrace`); a no-op while no trace is recording. */
object AndroidSectionTracer : SectionTracer {
    override fun begin(
        name: String,
        cookie: Int,
    ) = Trace.beginAsyncSection(name, cookie)

    override fun end(
        name: String,
        cookie: Int,
    ) = Trace.endAsyncSection(name, cookie)
}

private val cookies = AtomicInteger()

/**
 * The section [name] from the collection of this flow to its first value; also ended by completion, failure or
 * cancellation before one, and never twice. The values pass through unchanged.
 */
fun <T> Flow<T>.tracedUntilFirst(
    name: String,
    tracer: SectionTracer = AndroidSectionTracer,
): Flow<T> =
    flow {
        val cookie = cookies.incrementAndGet()
        var open = true

        fun close() {
            if (open) {
                open = false
                tracer.end(name, cookie)
            }
        }
        tracer.begin(name, cookie)
        try {
            collect {
                close()
                emit(it)
            }
        } finally {
            close()
        }
    }

/** The section [name] around [block], ended however it ends. */
suspend fun <T> SectionTracer.section(
    name: String,
    block: suspend () -> T,
): T {
    val cookie = cookies.incrementAndGet()
    begin(name, cookie)
    try {
        return block()
    } finally {
        end(name, cookie)
    }
}
