package dk.bjarkebjarke.tally.testing.android

/** One way back to the app: [run] returns true when it worked. */
class ReturnStep(
    val name: String,
    val run: () -> Boolean,
)

/** The first step that worked ([winner], null when none did) and why each step before it did not ([failures]). */
data class ReturnOutcome(
    val winner: String?,
    val failures: List<String>,
)

/**
 * M2-102: runs the steps in order until one works; later steps do not run. A step that returns false or throws counts
 * as failed, and the failure says which.
 */
fun returnByFirstStep(steps: List<ReturnStep>): ReturnOutcome {
    val failures = mutableListOf<String>()
    for (step in steps) {
        val outcome = runCatching { step.run() }
        if (outcome.getOrDefault(false)) return ReturnOutcome(step.name, failures)
        val error = outcome.exceptionOrNull()
        failures += "${step.name}: " + (error?.let { "threw ${it::class.simpleName}: ${it.message}" } ?: "did not work")
    }
    return ReturnOutcome(null, failures)
}
