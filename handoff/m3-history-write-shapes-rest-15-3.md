# Handoff: M3-15.3 and M3-15.3.2 (draft branch m3/history-write-shapes-rest-15-3)

A draft branch without a PR: it holds everything written for M3-15.3 before the split into three PRs (orchestrator, 2026-12-31). Do not merge it. Take the parts from it onto a branch of your own from `origin/main`. This file does not go to `main`.

## Goal
The write shapes of a list's history (its start, a log, each kind of entry with its item change), with `compat-9` and the compat run. M3.md H7, H8, H13, H18.

## The split
1. **M3-15.3.1** (PR of its own, first): the form for a field inside a map, `after/name`: `WriteShape.types` and `dataOf` in `firebase/test/compat.ts`. When it is merged, `main` has the newer version of these, so do not take them from here.
2. **M3-15.3** (`big-pr`): the shapes, `compat-9.json`, the scenarios, the test of each kind, the "My order" form.
3. **M3-15.3.2**: the other forms with their narrowed rules, and the `OldShape` (label `test:upgrade`).

## Done, and tested on 61ea7cc (the code of this branch)
- `compat-run.test.ts` on the emulator: 196 of 196. After that run one expression was reworded (`entry.after.have == false`), and only the 8 tests around it ran again: pass.
- `compat.test.ts`: 35 of 35. The Kotlin shape tests: pass, on 533b4fe; no Kotlin changed after it.
- `scripts/verify.sh` has NOT run on this branch, and nobody has reviewed it.

## Left for M3-15.3
- Kotlin: `HistoryShapes.kt`, its use in `WriteShapes.kt`, `WriteShapesTest.kt`, `compat-9.json` (check that 9 is still the next free number: M3-13 adds a fixture too; generate it again, do not edit it).
- `compat.ts`: `STARTED`, `NAMED_ENTRY`, `LOGGED`, `NO_ITEM_LOGGED`, `UNDONE`, the `history.*` rows of `SCENARIOS` and `OVERRIDES`, `NEW_ENTRY`, the names `uid`, `item`, `undoes`, `redoes` and `step` in `valueOf`, and `H_START` and `ENTRIES` in the form "on a list in My order".
- `compat-run.test.ts`: the test "compat-9 starts a history ...", `ENTERS`, `START`, `LOG`, and the three rows of `ORDERED` in `NARROWED`.
- Tag `trace: M3-15` beside `M3-15.3`: this is its integration level.

## Left for M3-15.3.2
- Take: every other form with `history.*` in its groups, and its rows in `NARROWED`, with the filter of alternatives in the test of `NARROWED`.
- Write: the `OldShape` for a list without `historyFrom`, with its test in `OldShapesEmulatorTest` (the start, a log, then a tick with its entry, read back). No line of it exists.

## What M3-15.3.1 changed after this branch
The runner on `main` is stricter than the one here. `dataOf` throws when a form or `OVERRIDES` gives a value in `after/`, when a form adds a field to a map or to the item of an entry, and for a map in a map. `types()` in `WriteShape.kt` takes a map only of a `set()`. The forms here do none of that, as far as I can read; the first run on the new runner shows it.

## Decisions made
- `step` other, before and late are one shape (a string), so they are values in `FORMS`, not writes of their own (implementer).
- An Undo of a removal is a write of its own, `history.restore`: the item comes back with its own `createdAt`, another type than an add's (implementer).

## Facts that save time
- `compat-run.test.ts` with all forms takes about 7 minutes here, near the 10-minute limit of a foreground command.
- "My order" must cover every write on a list that a fixture has (a test compares them), so its form goes with the fixture.
- A form's `world` over a document that the scenario has as null makes an empty document, so forms of an add are apart from those of a stored item.
- The rules read an absent name as `-` and an absent year as 1900, so the narrowed rules for one letter and for 1900 look at the entry, not at `validItemName` or `validYear`.
- The guard takes a string that starts with `"!` and a letter for a disabled test.

## Commands to resume
```
git fetch origin m3/history-write-shapes-rest-15-3
scripts/install-hooks.sh
cd firebase && npm ci --ignore-scripts && npx firebase emulators:exec --only firestore --project demo-tally "npx jest test/compat-run.test.ts"
```

## Waiting on the owner
- none
