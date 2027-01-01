package dk.bjarkebjarke.tally.data.list

/**
 * A point in a list delete that a test can stop at, as a process that ends there. [FLAG]: the flag is queued, or that
 * of a shared list is on the server (M2-330.1). [REFUSED]: the server refused the flag, and the list was read again.
 * [LOG]: a page of a log of the history is deleted, the last one with the log's document (M3-12.1.3). [CLEARED]: the
 * list says that its history is gone. [CLOSE], in an account deletion: a log of the user is about to be closed (M3-13).
 */
internal enum class PassStep { FLAG, REFUSED, READ, PAGE, LOG, CLEARED, CLOSE }
