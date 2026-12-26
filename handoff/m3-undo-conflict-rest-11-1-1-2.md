# Handoff: M3-11.1.1.2 / PR #1662 (branch m3/undo-conflict-rest-11-1-1-2)

Delete this file in the PR's final commit.

## Goal
What an Undo of a removal has not shown yet stays to be shown (M3.md H3 to H5). The task's notes are in `docs/tasks.toml`.

## Done
- The whole task and fix round 1 (R1-01 to R1-04, S1-01), with `main` merged in at cb0cb171.
- Fix round 2: S2-01 (test 5be51908, fix 93efd321, and what the self-review found in that fix: test 3b6e14fc, fix 08aea541). The histories of the nits S2-02 and R2-01 are in the row of M3-11.1.3. The PR text has the result of the full `scripts/verify.sh`.
- Status `done` is set in `docs/tasks.toml`. The PR text is current, with the review table.

## Next (in order)
1. Fix what review round 3 finds.
2. In the last commit delete this file.

## Decisions made
- One PR with `big-pr`, no split (orchestrator, comment 8089136950).
- Histories in which both my phones change an item that one of them removes are left to M3-11.1.3, in its row. The orchestrator has still to confirm that for the ones that `main` gets right (R1-03).

## Open findings
- None but the confirmation of R1-03, with which S2-02 and R2-01 belong.

## Commands to resume
```
git fetch origin m3/undo-conflict-rest-11-1-1-2 && git checkout m3/undo-conflict-rest-11-1-1-2
scripts/install-hooks.sh
./gradlew :core:domain:test --tests '*ConflictsTest' --tests '*OtherSideTest' --tests '*HistoryTest' --tests '*StepPlansTest'
```

## Facts that save time
- The pre-commit hook fails with "Number of loaded files in snapshots differs" after a change in `core/domain`: a stale KSP cache in the container. `ksp.incremental=false` in the Gradle user home fixes it.
- Run nothing else with Gradle beside `scripts/verify.sh`: the daemon was killed for lack of memory in `mutation`.
- `PartlyShownConflictsTest` reads a history as text; 1 is what a phone had seen at first, and the first entry has id 2. A history whose second Undo all ends elsewhere, as on `main`, needs a test of its own and no row of the table.

## Waiting on the owner
- Nothing.
