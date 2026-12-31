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
    /**
     * Each field's type name, as the fixture records it. A field inside a map of a `set()`, which goes whole, is
     * `after/name`; a name with a dot is a path of an `update()`, which changes that place alone.
     */
    fun types(): Map<String, String> =
        fields.entries
            .flatMap { (key, value) ->
                if (value is Map<*, *> && value.isNotEmpty()) {
                    check(method == Method.Set) { "no shape type for the map $key of $id, a ${method.wire}" }
                    value.map { (inner, held) -> "$key/$inner" to typeOf(held) }
                } else {
                    listOf(key to typeOf(value))
                }
            }.toMap()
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
        is Sentinel.ArrayUnion -> "arrayUnion"
        is Sentinel.ArrayRemove -> "arrayRemove"
        emptyMap<String, Any?>() -> "emptyMap"
        else -> error("no shape type for ${value::class.simpleName}")
    }
