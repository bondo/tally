package dk.bjarkebjarke.tally.data.trace

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onStart

/** Async trace sections (M2-41); stub, the behaviour follows after the tests. */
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

fun <T> Flow<T>.tracedUntilFirst(
    name: String,
    tracer: SectionTracer,
): Flow<T> = onStart { tracer.begin(name, 0) }

suspend fun <T> SectionTracer.section(
    name: String,
    block: suspend () -> T,
): T {
    begin(name, 0)
    return block()
}
