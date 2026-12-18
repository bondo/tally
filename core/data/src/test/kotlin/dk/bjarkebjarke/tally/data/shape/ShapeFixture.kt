package dk.bjarkebjarke.tally.data.shape

import java.io.File

/** A fixture's write as recorded: the shape without its values. */
internal data class Recorded(
    val method: String,
    val path: String,
    val actor: String,
    val batch: String?,
    val fields: Map<String, String>,
)

/** A checked-in write-shape set (firebase/test/compat/compat-N.json), read by the shape tests. */
internal class ShapeFixture(
    val name: String,
    val writes: Map<String, Recorded>,
) {
    /** What differs between this fixture and [actual], one line each, naming the write and the field. */
    fun differences(actual: List<WriteShape>): List<String> = error("not yet: ${actual.size}")

    companion object {
        fun newest(dir: File): ShapeFixture = error("not yet: $dir")

        fun parse(text: String): ShapeFixture = error("not yet: ${text.length}")

        fun render(
            name: String,
            shapes: List<WriteShape>,
        ): String = error("not yet: $name ${shapes.size}")
    }
}
