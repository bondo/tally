# Handoff: M3-15.3 (branch m3/history-write-shapes-15-3)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
The write shapes of a list's history (its start, a log, each kind of entry with its item change), with `compat-9` and the compat run. Row M3-15.3, M3.md H7, H8, H13, H18.

## Done
- f8125b5: a fixture says a field inside a map as `after/name`. 533b4fe: `HistoryShapes.kt` and the generated `compat-9.json`.
- f33cf92: the runner's `dataOf`; `after/…` is always what the item's write in the batch sends.
- 61ea7cc: scenarios, forms and narrowed rules. `compat-run.test.ts` passes 196 of 196 (one expression was reworded after that run; the 8 tests it touches pass again). `compat.test.ts` 35 of 35, the Kotlin shape tests pass.
- Not run yet: `scripts/verify.sh`. No PR is open.

## Next (in order)
1. The orchestrator's answer on the split: the branch has 731 hand-written counted lines and 1,047 of the fixture. Proposed: this PR keeps the shapes, the fixture, the runner, the scenarios, the test of each kind and the "My order" form (about 480); a new row M3-15.3.1 takes the other forms with their narrowed rules and the `OldShape` (about 340).
2. After the split: `OldShape` for a list without `historyFrom` with its test in `OldShapesEmulatorTest` (label `test:upgrade`), the `after/name` form in `docs/TESTING.md` section 10, the sizes in M3.md section 5, the rows in `docs/tasks.toml`.
3. Verifier self-review, full `scripts/verify.sh`, draft PR, then the size with and without the fixture to the orchestrator.

## Decisions made
- `step` other, before and late are one shape (a string), so they are values in `FORMS`, not writes of their own (implementer).
- An Undo of a removal is a write of its own, `history.restore`: the item comes back with its own `createdAt`, another type than an add's (implementer).

## Open findings
- None; not reviewed.

## Commands to resume
```
git fetch origin m3/history-write-shapes-15-3 && git checkout m3/history-write-shapes-15-3
scripts/install-hooks.sh
cd firebase && npm ci --ignore-scripts && npx firebase emulators:exec --only firestore --project demo-tally "npx jest test/compat-run.test.ts"
```

## Facts that save time
- `compat-run.test.ts` takes about 7 minutes here, near the 10-minute limit of a foreground command.
- "My order" must cover every write on a list that a fixture has (a test compares them), so its form stays with the fixture.
- A form's `world` over a document that the scenario has as null makes an empty document, so forms of an add are apart from those of a stored item.

## Waiting on the owner
- none
