package dk.bjarkebjarke.tally.data.list

/**
 * A point in a list delete that a test can stop at, as a process that ends there. [FLAG]: the flag is queued, or that
 * of a shared list is on the server (M2-330.1). [REFUSED]: the server refused the flag, and the list was read again.
 */
internal enum class PassStep { FLAG, REFUSED, READ, PAGE }
