# Handoff: M2-79 (branch m2/queued-writes-rules-79, PR #1053)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M2-79 (docs/tasks.toml row; docs/TESTING.md section 10, V4): queued writes the live rules reject are told of, and the gate reads again.

## Done
- Data/domain: failing tests 504f6dc, fix dfd7c0e (Rejected after its resend: Show; QueuedWritesRulesEmulatorTest).
- App: failing tests 85ae181, fix 56b3057 (UpdateRechecks, ChangesDropped snackbar en/da plurals), coverage tests after it.
- Size above 500 counted lines: split proposed to the orchestrator (data/domain half vs app half); no review round yet.
- 4 goldens `OpenListDropped_{en,da}_{light,dark}.png` recorded locally, NOT pushed (guard: no `golden-update` label).

## Next (in order)
1. The orchestrator's split decision; then the full `scripts/verify.sh` before ready (only `--fast` + targeted tests ran).
2. After `golden-update`: `scripts/screenshots.sh record` (or the `OpenListScreenshotTest.dropped*` tests), commit the 4 PNGs, push.
3. Verifier nits not done: drop the default `rechecks` in OpenListViewModel's primary constructor; keep ListGone over ChangesDropped.

## Decisions made
- One `ItemDenial(Rejected)` per dropped change (Items.denials contract: one per denied batch); the screen merges them into one message with the count (implementer reading of "one rejected-change event").
- The "list deleted" negative case uses `deleting: true` (Delete list started, L4), which the read-back treats as Unreadable like a gone list.

## Facts that save time
- `scripts/verify.sh --fast` took 35m43s here; pre-push runs the unit tests, so a failing-test commit is pushed with its fix.

## Waiting on the owner
- SYNC-02.6 wording in docs/product/stories.md (marked in the PR body).
