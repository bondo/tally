package dk.bjarkebjarke.tally.totp

/** The dark and light squares of a QR code, without the quiet zone around it. */
class QrMatrix private constructor(
    val size: Int,
    private val dark: BooleanArray,
) {
    /** Whether the square at [x], [y] is dark; anything outside the code is light. */
    operator fun get(
        x: Int,
        y: Int,
    ): Boolean = x in 0 until size && y in 0 until size && dark[y * size + x]

    companion object {
        /** The code of [text]. */
        fun of(text: String): QrMatrix = TODO("M2-49.5: encode ${text.length} characters with ZXing")
    }
}
