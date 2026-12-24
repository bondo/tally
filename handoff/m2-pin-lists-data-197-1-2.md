# Handoff: M2-197.1.2 (branch m2/pin-lists-data-197-1-2)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M2-197.1.2 (docs/tasks.toml, M2.md section 8): the pins in my users doc and the Lists screen's order from them.

## Done
- All of it: 9ba18d73 (tests first), 8f411a3c (implementation), then the self-review fixes (the commit before this one).
- Full `scripts/verify.sh` on 8f411a3c passed (2675 s); `verify.sh --fast` on the fixes passed (1054 s).
- No PR: 706 counted lines by hand plus 587 generated (compat-2.json) is above the 500 for a split (ORCHESTRATION §7.1).
- The androidTest files are compiled only: no Android emulator here, so CI's `ui` job is their first run.

## Next (in order)
1. Orchestrator's decision: split (below), or one PR with `big-pr`.
2. Split A, M2-197.1.2, about 490 by hand + 587 generated: domain `PinnedLists` + test, `FirestorePinnedLists`, payloads
   and write-shape tests, compat-2 and the compat tests, `OldShape`, `PinnedListsEmulatorTest` without
   `aPinDoesNotGiveTheMembership...` and `aListNoLongerShared...`.
3. Split B, new M2-197.1.3 (after A), about 220: `ListsViewModel` (`ListViewSources`) and its test, the `ListModule`,
   `ListTestModule` and `OpenListOfflineBannerWiringTest` bindings, `FakePinnedLists`, `distinctUntilChanged` and the two
   emulator tests above. M2-197.1 is then done when B merges.
4. Before review: fix docs/tasks.toml for the split (it marks M2-197.1 and M2-197.1.2 done now), delete this file,
   merge main (moved, no conflicts on 2026-12-24).

## Decisions made
- No PR and no split on my own: the implementer prompt says to report a PR above 500 instead of opening it.

## Open findings
- Self-review: no blocker or major; 4 minors and 6 nits, all fixed except the size (this file).

## Commands to resume
```
git fetch origin m2/pin-lists-data-197-1-2 && git checkout m2/pin-lists-data-197-1-2
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- Labels for the data PR: `test:upgrade` and `big-pr` (the orchestrator adds them).
- The task row: merge only after the owner approved the deploy of M2-197 (#1456's body says it is live).

## Waiting on the owner
- none
