package dk.bjarkebjarke.tally.testing.android

/**
 * M2-105 (#1101): the field texts once the screen shows its fields. Right after a rotation the dialog is rebuilt and
 * one read can find no text field at all; [read] is repeated until it finds some, for at most [timeoutMs] on [clock],
 * and the last (empty) read is returned when none show up. A field with empty text is a field.
 */
fun fieldsAfterRecreate(
    timeoutMs: Long,
    clock: PollClock,
    read: () -> List<String>,
): List<String> = pollUntil(timeoutMs, clock, read) { it.isNotEmpty() }.orEmpty()
