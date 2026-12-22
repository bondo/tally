# Handoff: M2-120 (branch m2/emulator-connect-retry-120)

Delete this file in the PR's final commit.

## Goal
M2-120 (docs/tasks.toml): retry an emulator connect that could not be opened, in one shared place; remove the copies.
Finding T-03, comment 7929341938 on #1207.

## Done
- Shared retry with tests: e34b11ac (red), 478d6ebf, fabce520, 239bad5c.
- The five copies use the shared helpers: 650f91e0 (compiles and passes detekt; not run on an emulator, none here).
- Verifier self-review: no blocker or major. Its two missing-test minors are fixed. Open, for the PR body:
  - CI does not show the retries (M2-120.2).
  - Four copies give up on a connect sooner: 3 x 2 s, where Seed had 20 s and three app tests had no timeout.

## Next (in order)
1. Wait for the orchestrator's decision: 651 counted lines, so no PR is open yet. Proposed split:
   A (this branch, about 445): ConnectRetry, EmulatorRest, Reachability, their tests, the task rows; M2-120 stays todo.
   B (about 210, after A merges): 650f91e0 (app tests, Seed.kt, EmulatorAccounts, EmulatorAdminReads); sets M2-120 done.
2. For A: revert 650f91e0 except docs/tasks.toml, set M2-120 back to todo, open the draft PR. No force-push.

## Facts that save time
- Orchestrator #182 (session_013srDQiWHHRgd4RYwsuGGc9) replaced #181: send blocking messages there. It asks for one
  line on #1209 in the PR's WORKER-RESULT; keep the scope, claim no fix. Line to use: "#1209: not shown to be the same
  cause (the connection opened and was then dropped, inside the Auth SDK); adb reverse would be expected to help only
  if the drop is on the 10.0.2.2 path, and nothing shows where it is."
- Full verify.sh: unit-tests and coverage fail only on the two NoNoOp architecture tests (#1202, fixed by PR #1203).
- verify.sh ran past the 30 min background limit: screenshots, hook-tests, prompt-rules-tests, firebase-rules
  reported nothing. Nothing here touches them.

## Waiting on the owner
- none
