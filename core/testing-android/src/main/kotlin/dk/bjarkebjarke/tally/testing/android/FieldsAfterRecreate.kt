package dk.bjarkebjarke.tally.testing.android

/** M2-105 (#1101): the field texts once the recreated screen shows its fields; stub, the fix follows. */
fun fieldsAfterRecreate(
    timeoutMs: Long,
    clock: PollClock,
    read: () -> List<String>,
): List<String> = pollUntil(timeoutMs, clock, read) { true }.orEmpty()
