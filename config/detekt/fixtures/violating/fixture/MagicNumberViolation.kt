package fixture

// MagicNumber: a bare literal in main code is named by a constant (tests are excluded in detekt.yml).
fun scaled(value: Int): Int {
    return value * 4242
}
