package dk.bjarkebjarke.tally.trace

/** M2-153: keeps the sections it was told to begin and end, in order. */
class RecordingSectionTracer : SectionTracer {
    val events = mutableListOf<String>()

    /** The events without their cookies. */
    val names get() = events.map { it.substringBeforeLast(' ') }

    override fun begin(
        name: String,
        cookie: Int,
    ) {
        events += "begin $name $cookie"
    }

    override fun end(
        name: String,
        cookie: Int,
    ) {
        events += "end $name $cookie"
    }
}
