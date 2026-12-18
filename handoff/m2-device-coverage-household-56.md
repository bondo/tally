# Handoff: m2/device-coverage-household-56 (M2-56, PR 1037)

State: HouseholdManagementTest passes in the ui job (the one red task on 38a52f13 was the process-death flake #1052, rerun by the orchestrator).
Review: R1 (blocker invite link, major back on Lists) fixed; R2-01 retry keys on #1051's signature (app says failed and the server holds one more invite), R2-02 and R2-03 done. R1-03 (named deleted notice needs a test where A stays signed in) is a nit left to the decider.
Known: the invite step retries once for #1051 (`// Works around #1051; remove with its fix.`); the failure message carries the invite facts and the Firestore log.
Next: if the ui job fails, read its log with gh api repos/bondo/tally/actions/jobs/<id>/logs.
