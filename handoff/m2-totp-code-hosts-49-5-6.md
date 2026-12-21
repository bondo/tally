# Handoff: M2-49.5.6 (branch m2/totp-code-hosts-49-5-6)

Delete this file in the PR's final commit.

## Goal
M2-49.5.6 part 1 (this PR): SecondFactorHost, the start's finish of a deletion hosting it, SecondFactorScreenScreenshotTest + goldens. Part 2 is row M2-49.5.6.1 (not in this PR).

## Done
- Part 1 code and tests pushed; part 2 cut out (orchestrator decision: split at 714 counted lines).

## Next (in order)
1. Goldens (patch-round flow, owner decision 7897304614): the goldens commit stays local until the orchestrator sends the push step; re-record with `scripts/screenshots.sh record` if it is gone.
2. Delete this file in the final commit.
3. Part 2 (M2-49.5.6.1, branch from main after this merges): AccountScreens gets `TwoStepModels(enrol, code)` instead of the `totpEnrol` parameter (detekt: max 6 constructor parameters) and wraps `ChangePasswordRoute` and `AccountRoute` in `SecondFactorHost(needed, shown, done, expired, codeStep) { ... }` with the change password and Delete account view models' `secondFactorNeeded`/`secondFactorShown`/`secondFactorDone`/`secondFactorExpired`; `codeStep` is a `SecondFactorStep` lambda over `SecondFactorRoute(twoStep.code, ...)`; MainActivity passes `TwoStepModels(totpEnrolModel, secondFactorModel)`; tests: `AccountSecondFactorHostsTest` (change password and Delete account: shows, accepted, back, expired; `idleDeleteAccountViewModel(..., reauthAnswer)`), AccountScreensTest updated. A first version exists in the first container's local branch `parked-part2` only; redo from this text.

## Facts that save time
- Container had Maven Central 429 for Gradle: the pre-commit hook (spotless/detekt) could not run, so nothing Kotlin was committed.
- Commands: `git fetch origin m2/totp-code-hosts-49-5-6 && git checkout ...; scripts/install-hooks.sh; scripts/verify.sh --fast`.

## Waiting on the owner
- none
