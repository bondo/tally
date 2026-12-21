# Handoff: M2-45 (branch m2/startup-update-gate-45)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
The update gate answers from the stored minimum first, then the fetched one (#713 fix 2a; docs/milestones/M2.md section 6).

## Done
- Gate, `UpdateRechecks` (changed answers only), START-01.5 and P10 wording, task status done.
- Self-review (verifier) done at d41a779; its two majors (emulator test race, signed-out cleanup order) and the
  `UpdateScreenTest` minor are fixed with `UpdateGate.firstRead()`.
- `SignedOutStartTest` initialises `FirebaseApp` itself (on main it fails when run alone).

## Next (in order)
1. When the #1202 fix (PR #1203) has merged: merge `origin/main` (merge commit; #1205 also touches docs/tasks.toml), run
   `scripts/verify.sh`, `git push -u origin m2/startup-update-gate-45`, open the draft PR.
2. Ask in the WORKER-RESULT for the `measure:startup` label; put the figures (P, P-RTT, O; base and head) in the PR body.
3. Delete this file.

## Decisions made
- A successful fetch replaces the stored answer, so a lowered minimum lets the app in again after one round trip.
- The list-delete resume can start in that round trip on an outdated app (documented in `StartListDeletes`): accepted
  home, self-heal and deletion resume already ran beside the config read.
- Product docs are in this PR because the task row says so (owner-only approver).

## Open findings (self-review, for the PR body)
- Nits left: a failed `store.save` makes a recheck answer with the old minimum first; no ViewModel test past the 5 s limit.

## Facts that save time
- Full `scripts/verify.sh` at 03953ff: 2321 s; failed only on `docs-check` (fixed after) and the two `NoNoOp` tests of
  #1202 (with them `coverage`, `coverage-xml`, `coverage-impact`). `:app:testDebugUnitTest` passed (1782 tests).
- Emulator tests (`androidTest`) were compiled only; CI runs them.
- The startup figures may barely move in CI: a signed-in start still waits for the self-heal reads until M2-46.

## Waiting on the owner
- none
