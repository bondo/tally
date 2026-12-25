# Handoff: M2-270.4 (branch m2/my-order-moves-270-4-2)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
The moves of My order in `core/domain`, part 2 of M2-270.4 (docs/milestones/M2.md section 9; docs/tasks.toml row M2-270.4).

## Done
- Code and tests, on top of part 1 at 4ee396f (merged in e2366a1). M2-270.4 set to `done`; K4 and K5 updated in M2.md.
- Full `scripts/verify.sh` on e2366a1: all steps passed (some skipped), 2083 s, mutation 1249 s.
- Self-review (verifier, on the first version): 1 major, 4 minor, 3 nits, all addressed in f976a0b and d61f871.

## Next (in order)
1. The orchestrator decides on size: 590 counted lines against part 1 (limit 500, CI guard fails above 600).
2. Once #1583 is in `main`: merge `origin/main`, check the diff holds only this task, delete this file, open the draft PR.
3. PR body: the size; the turns scale case runs 300 turns, so M2.md's "about 800 places" over 2,000 turns is not held by a test.

## Decisions made
- `move` gives an unconfirmed add a step after the row above, never a place from this phone's clock guess; `sort` stays as part 1 has it (implementer).
- Adds above the old place are written only when an unconfirmed add ends up above the moved item (implementer).
- With no room at an end (only a modified app writes such places) the list is renumbered with places of `start`, so later adds stay last (implementer).

## Open findings
- none above nit.

## Commands to resume
```
git fetch origin m2/my-order-moves-270-4-2 && git checkout m2/my-order-moves-270-4-2
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- `app:kspDebugKotlin` fails with "Number of loaded files in snapshots differs": `rm -rf app/build/kspCaches app/build/generated/ksp`.
- The mutation step once lost the Gradle daemon to lack of memory; `./gradlew --stop` and stopping the idle Kotlin daemon fixed it.

## Waiting on the owner
- none
