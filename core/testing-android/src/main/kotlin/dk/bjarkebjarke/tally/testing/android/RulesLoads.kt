package dk.bjarkebjarke.tally.testing.android

/**
 * M2-260.1: the rules this process last sent to each emulator port. The emulator compiles a text each time it gets
 * one, also the one it holds, and nearly every test sends the project's rules before it starts. Only this process
 * changes the rules while its tests run, so a text it sent last is not sent again. After a failed send the port's
 * rules are unknown, and the next text is sent whatever it is.
 */
internal class RulesLoads {
    private val held = mutableMapOf<Int, String>()

    @Synchronized
    fun load(
        port: Int,
        rules: String,
        send: () -> Unit,
    ) {
        if (held[port] == rules) return
        held.remove(port)
        send()
        held[port] = rules
    }
}
