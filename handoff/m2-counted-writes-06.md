# Handoff: M2-06 counted item writes and the sync simulation (branch m2/counted-writes-06, PR #667)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M2-06 (docs/tasks.toml): pure planner and denied-write classifier for counted item writes (M2.md L2, L8) and the
multi-replica sync simulation (#39, domain half of #207). Files: `core/domain/.../domain/list/CountedWrites.kt`,
`core/domain/src/test/.../domain/list/CountedWritesTest.kt`, `SyncSimulationTest.kt`.

## Done
- Round 0: 1c90a23 (red stub), d29cd36 (green), 0f16b08 (M2-06 status done).
- Round 1, all six findings fixed: 9aff741 (red: negative case, rules without the haveCount check), ad14797 (the model
  server applies batch increments), c8bdae7 (KDoc contract: ServerView is a server read after the denial; Rejected is
  resent once, an Undo with createdBy null; M2.md L2 sentence; M2-20 notes take S1-02). verify.sh all passed. 524 lines.
- Round 2 is changes_requested (primary comment 7466111600, second 7465950762). Nothing fixed yet; this handoff is
  written at the context limit instead.

## Next (in order): round 2 fix round, test-first where it is code
1. `git merge --no-edit origin/main` (merge commit): main has #646 (M2-03), whose M2-06 row and PLAN 3.1 say M2-06
   classifies a denied delete step of a deleting list (L4) as finished, never access lost (R2-03). Read both after merging.
2. R2-01 = S2-02 (minor): ServerView KDoc says a `Source.SERVER` read is "without the client's pending writes"; Firestore
   merges pending writes into it. Correct the contract to what the read gives (see both findings' recommendations).
3. R2-02 = S2-01 (minor): add a guard so neither Stale nor Rejected is resent when the same client made a later change of
   that item (queued or already sent). Negative test first in SyncSimulationTest: a tick then an untick made offline must
   not end ticked. The sim's drain() today only checks `replica.queue` for Stale (sent changes are not covered).
4. R2-03 (minor): cover L4's deleting list (e.g. `deleting` on ServerView.Readable and a kind or rule for a denied delete
   step) with a table test, or move it to a todo row in docs/tasks.toml with the reviewer's reasoning if out of scope.
5. R2-04 (nit): a test comment still says Rejected is never resent (CountedWritesTest table comment).
6. R2-05 (nit): M2-20's notes narrow S1-02 to ListFull and say "dropped"; reword per the finding.
7. R2-06 = S2-03 (nit, M2-20 size): accepted as nits by the orchestrator, no change.
8. `scripts/verify.sh` with `PATH=/usr/local/bin:$PATH` (the local `/root/.local/bin/ruff` 0.17.5 shadows the pinned
   0.17.6 and fails python-lint), push, update the PR body (review table row 2, size), post the WORKER-RESULT on #667.

## Decisions made
- Denial kinds: Benign, ItemRemoved, ListFull, Stale (a delete planned on an old have: replan and resend), Rejected (not
  explained by counts: resent once, an Undo with createdBy null, then dropped), AccessLost (only an unreadable list).
- Size: the PR is above the 500 soft limit (524) and under the 600 guard; the orchestrator accepted that, report the count.

## Facts that save time
- ktlint forces multi-line signatures for 2+ parameters; detekt cyclomatic limit 14 and one jump per loop.
- Every denial kind except Rejected appears dozens of times per 400 runs, so `kinds == entries - Rejected` does not flake.
- The pre-commit hook runs spotless and detekt; `:core:domain:test --tests 'dk.bjarkebjarke.tally.domain.list.*'` runs
  the M2-06 tests in about 10 s.
