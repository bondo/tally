package dk.bjarkebjarke.tally.testing.android

/** M2-260.1: the rules this process last sent to each emulator port. */
internal class RulesLoads {
    fun load(
        port: Int,
        rules: String,
        send: () -> Unit,
    ) {
        require(port > 0 && rules.isNotEmpty()) // a stub: every text is sent, as before
        send()
    }
}
