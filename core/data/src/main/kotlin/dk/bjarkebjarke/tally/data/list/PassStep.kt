package dk.bjarkebjarke.tally.data.list

/**
 * A point in a list delete that a test can stop at, as a process that ends there. [REFUSED]: the server refused the
 * flag, and the list was read again.
 */
internal enum class PassStep { FLAG, REFUSED, READ, PAGE }
