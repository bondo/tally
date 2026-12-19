# Handoff: M2-49.4 TOTP enrol and turn-off view models (branch m2/totp-viewmodels-49-4, PR #1126)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
View models for wireframes 29 and 30 (AUTH-09.1, .2, .4, .5), docs/tasks.toml row M2-49.4. Fix round 1 of PR #1126
(findings comment 7872666667, orchestrator #169's request).

## Done
- 58ba90b failing tests with compiling stubs; 877a02e3 implementation, TotpModule, tasks.toml M2-49.4 done. Draft PR #1126.
- Local `verify.sh --fast` passed apart from spotless (fixed). The two new test classes pass (`:app:testDebugUnitTest --tests '*totp.*'`).
- Fix round 1 NOT started: this session handed off at once (context).

## Next (in order)
1. R1-01 (major, 572 counted lines, limit 500): split by concern, per the reviewer. Add planner rows M2-49.4.1 (TotpEnrolViewModel,
   test, TotpModule, about 360 lines) and M2-49.4.2 (TotpTurnOffViewModel, test, about 210 lines) in docs/tasks.toml, M2-49.4 closing when
   both are done (set M2-49.4 back to todo or keep it as the parent per the M2-49 pattern; check how M2-49 does it). The split is a
   process decision on a pushed PR: if unsure of the mechanics (a new branch for part B, reuse of #1126 for part A), ask the orchestrator.
   Alternative: the owner's big-pr record (ORCHESTRATION §1.1).
2. R1-04 (minor, test-first): tests with a suspending wrapper over FakeTotpMultiFactor (CompletableDeferred): busy true during a call, a
   second tap asks nothing, closed() during a call keeps the state, an edit during a WrongCode call leaves codeWrong false; the same
   for TotpTurnOffViewModel.turnOff. Commit the failing test first (only the mutants in the finding make them fail, so write them
   against a mutated copy first to see them fail for the right reason, then the real code).
3. R1-03 (minor): KDoc of TotpEnrolViewModel: only the view model's state is cleared on closed(); the singleton adapter keeps the last key
   until the next start or a successful finish. A `cancelEnrollment()` on the port is a follow-up (docs/FOLLOW-UPS.md).
4. R1-02 (major): an integration test under core/data/src/androidTest tagged `trace: M2-49.4 ...` (TotpEmulatorTest-style: isEnrolled
   false and unenroll Done for a password user with no factor; NotSignedIn for start and unenroll). Needs the emulator suite; check
   `python3 -I scripts/coverage_model.py --json` lists M2-49.4 as covered after. Or the planner records a changed class or level.
5. Run `scripts/verify.sh --fast` (UI/viewmodel task, owner decision 7541673061), push, post WORKER-RESULT with each finding's status.

## Decisions made
- Stubs committed first so tests compile (the pre-commit hook rejects non-compiling code); detekt rejects unused stub parameters, so stubs use them trivially.
- TotpModule provides FirebaseTotpMultiFactor as a @Singleton (it keeps the pending key between start and finish).

## Open findings
- R1-01 major open, docs/tasks.toml:4525. R1-02 major open, TotpEnrolViewModelTest.kt:18. R1-03 minor open, TotpEnrolViewModel.kt:23.
  R1-04 minor open, TotpEnrolViewModelTest.kt:22.

## Commands to resume
```
git fetch origin m2/totp-viewmodels-49-4 && git checkout m2/totp-viewmodels-49-4
scripts/install-hooks.sh
scripts/verify.sh --fast
```

## Facts that save time
- verify.sh --fast takes about 32 minutes locally, mostly hook-tests (19 min) and firebase-rules (18 min); run it in the background and wait with an until-loop on its output; do not wrap it in `timeout`.
- Maven Central gave a 429 once during the commit hook; waiting and retrying worked.
- `./gradlew spotlessApply` fixes formatting; `--fast` skips unit tests, so run the new test classes on their own.

## Waiting on the owner
- none
