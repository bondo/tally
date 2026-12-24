package dk.bjarkebjarke.tally.testing.android

/** The command that reads the app's Firestore warnings from [millis] (the device's clock) on. */
fun firestoreLogSince(millis: Long): String = "$millis"

/** What a timed-out Create household says before the screen (M2-228, #1453). */
fun createFacts(
    log: String,
    server: String,
): String = log + server
