# Handoff: M2-45 (branch m2/startup-update-gate-45)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
The update gate answers from the stored minimum first, then the fetched one (#713 fix 2a; docs/milestones/M2.md section 6).

## Done
- Gate, `UpdateRechecks` (changed answers only), START-01.5 and P10 wording, task status done; draft PR #1216.
- Round 1 (comment 7932118222): main merged; R1-01 fixed (cleanup starts at Ready again, the cut config read is made
  again, #407); R1-02 moot (`firstRead()` removed).

## Next (in order)
1. Startup figures (R1-03; P, P-RTT, O; base and head) into the PR body once the job has run.
2. Later review rounds; delete this file before the PR is ready.

## Decisions made
- A successful fetch replaces the stored answer, so a lowered minimum lets the app in again after one round trip.
- The list-delete resume can start in that round trip on an outdated app (documented in `StartListDeletes`): accepted
  home, self-heal and deletion resume already ran beside the config read.
- Product docs are in this PR because the task row says so (owner-only approver).

## Open findings (self-review, for the PR body)
- Nits left: a failed `store.save` makes a recheck answer with the old minimum first; no ViewModel test past the 5 s limit.

## Facts that save time
- Full `scripts/verify.sh` after merging main (96ed9433): all steps passed (some skipped), 1917 s.
- Emulator tests (`androidTest`) were compiled only; CI runs them.
- The startup figures may barely move in CI: a signed-in start still waits for the self-heal reads until M2-46.

## Waiting on the owner
- none
