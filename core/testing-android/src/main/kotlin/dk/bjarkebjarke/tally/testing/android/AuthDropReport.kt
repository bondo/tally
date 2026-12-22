package dk.bjarkebjarke.tally.testing.android

/** M2-139 (#1209): not written yet; see AuthDropReportTest. */
class AuthDropReport(
    val nowMs: () -> Long,
    val connect: () -> Unit,
) {
    fun answered() = Unit

    fun explain(failure: Throwable): Throwable = failure

    fun <T> around(block: () -> T): T = block()

    companion object {
        /** The test process's one report: Auth's answers outlast a test, as its kept connections do. */
        val SHARED =
            AuthDropReport({ System.nanoTime() / 1_000_000 }) {
                EmulatorRest.requireReachable(EmulatorRest.HOST, EmulatorRest.AUTH_PORT, "Auth")
            }
    }
}
