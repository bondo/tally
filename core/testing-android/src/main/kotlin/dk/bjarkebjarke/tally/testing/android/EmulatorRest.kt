package dk.bjarkebjarke.tally.testing.android

/** The Firebase emulators' REST calls for androidTest code (M2-50). */
object EmulatorRest {
    fun seedDocument(
        path: String,
        fields: Map<String, String>,
        port: Int = 8080,
    ): Unit = error("M2-50: not written yet: $path $fields $port")
}
