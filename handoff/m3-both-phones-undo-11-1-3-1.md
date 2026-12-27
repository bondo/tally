# Handoff: M3-11.1.3.1 / PR #1777 (branch m3/both-phones-undo-11-1-3-1)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
The fix round after review round 2 of #1777: tests and texts only, **no behaviour change**. The row is M3-11.1.3.1 in
`docs/tasks.toml`; the rest of the work is the row M3-11.1.3.1.1.

## Done
- Round 1 fixes, 5dcc133..793362c; `main` (f963fe69) merged in d855a52, the head that round 2 reviewed. Full
  `scripts/verify.sh` green on 793362c (78 min, mutation 2741 s); on d855a52 `--fast` and all 1,343 domain tests.
- Nothing of the round 2 fix round is started: this file is the only commit since d855a52.

## Next (in order)
Findings: comments 8130709860 (R2) and 8130409287 (S2). Each gives its histories in full; copy them from there.
1. Merge `origin/main` with a merge commit if it moved in the files of this PR. At 2026-12-27T21:28Z it had moved in
   `docs/tasks.toml` (d652189), not in `core/domain`.
2. `TwoPhonesConflictsTest.kt`, three rows that pass on this head and each fail without the condition that they hold:
   - `CASES`: the history of R2-01 (1), `=> Tea, Milk, - | -`, and that of S2-02, `=> Tea/1980, Milk, - | -`;
   - the list of the ITEM-07.4 test ("Redo is off once ..."): the history of R2-01 (2), `to "-"`.
   Check each once against its change to `StackFold.kt` (in the finding), and undo that change.
3. The "always" sentence, one wording for S2-01 and R2-02, in the row M3-11.1.3.1 and in the Scope of the PR text:
   "always with one edit or removal on each of two phones that never saw each other, when she wrote before both and
   neither phone had seen any of it, however they undid and redid it".
4. The note of M3-11.1.3.1.1: the three histories of S2-01, that of R2-02, the first one of R2-03 (Redo all must end),
   and a split point (R2-04), for example what the title says first, then the edits of two phones as a second PR.
5. Update the PR text (Scope, review table for round 2, test evidence), post the WORKER-RESULT on the PR, and send the
   orchestrator one line.

## Decisions made
- S1-01 gets no code change (orchestrator #255): its histories are in the row M3-11.1.3.1.1, and R2 marks it fixed.
- R2-03 only adds its history to that row.
- The Redo of an add stays on, also when the item is there again: turning it off breaks the random test of
  `RefusedStepTest`, which belongs to another task (793362c).

## Open findings
- R2-01 minor open, `StackFold.kt:82` and `:107`; S2-02 minor open, `StackFold.kt:107`; S2-01 minor open, `docs/tasks.toml`
- R2-02, R2-03, R2-04 nit open, `docs/tasks.toml`

## Commands to resume
```
git fetch origin m3/both-phones-undo-11-1-3-1 && git checkout m3/both-phones-undo-11-1-3-1
scripts/install-hooks.sh
./gradlew -q :core:domain:test --tests '*TwoPhonesConflictsTest'
python3 scripts/tasks.py validate && python3 scripts/trace_check.py check && python3 scripts/docs_check.py
scripts/verify.sh
```

## Facts that save time
- "Number of loaded files in snapshots differs" from a `ksp...Kotlin` task is stale local state, not the code: run
  `./gradlew --stop`, delete the directory kspCaches in the build directory of `app` and try again. Gradle builds side by side in two worktrees bring it on.
- After a merge of `main` the pre-push hook runs the hook tests and all unit tests, about 15 minutes: push in the background.
- Size: 442 counted lines without this file, 499 with it, so delete it in the same push as the fixes; stay under 500.
- The orchestrator changes often: take the one that holds the lock in the state issue, #1704.

## Waiting on the owner
- none
