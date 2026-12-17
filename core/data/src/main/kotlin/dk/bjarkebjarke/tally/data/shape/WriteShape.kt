package dk.bjarkebjarke.tally.data.shape

import java.time.Instant

/** How a write reaches the document (M2-76). */
internal enum class Method(
    val wire: String,
) {
    Set("set"),
    SetMerge("set-merge"),
    Update("update"),
    Delete("delete"),
}

/** A field value that is not data: the server's time, a counter step, a field removal. */
internal sealed interface Sentinel {
    data object ServerTimestamp : Sentinel

    data class Increment(
        val by: Long,
    ) : Sentinel

    data object Delete : Sentinel
}

/**
 * One write the app sends, as the rules see it (M2-76): its [path] template, [method], the [actor] it runs as, the
 * [batch] it commits in (null when alone) and its [fields] built from placeholder inputs. Only the shape is kept.
 */
internal data class WriteShape(
    val id: String,
    val method: Method,
    val path: String,
    val actor: String,
    val batch: String?,
    val fields: Map<String, Any?> = emptyMap(),
) {
    /** Each field's type name, as the fixture records it. */
    fun types(): Map<String, String> = fields.mapValues { (_, value) -> typeOf(value) }
}

internal fun typeOf(value: Any?): String =
    when (value) {
        null -> "null"
        is String -> "string"
        is Boolean -> "bool"
        is Int, is Long -> "int"
        is Instant -> "timestamp"
        Sentinel.ServerTimestamp -> "serverTimestamp"
        is Sentinel.Increment -> "increment"
        Sentinel.Delete -> "delete"
        else -> error("no shape type for ${value::class.simpleName}")
    }

/** Every write the app sends, in the order the fixture lists them. */
internal object WriteShapes {
    val all: List<WriteShape> = emptyList()
}
