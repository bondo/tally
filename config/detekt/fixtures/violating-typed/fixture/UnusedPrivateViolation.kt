package fixture

// UnusedPrivateFunction and UnusedPrivateProperty: private members nobody uses are dead code.
class Holder {
    private val neverRead = "x"

    private fun neverCalled() {}
}
