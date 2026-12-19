# Handoff: M2-80 read-only lists (branch m2/read-only-lists-80-2)

Delete this file in the PR's final commit.

## Goal
M2-80: lists with a newer schemaVersion open read-only (docs/tasks.toml M2-80, M2-80.1 to M2-80.4).

## Done
- This PR = M2-80.1: ReadOnly outcomes on ListRename/ListSharing/ListDeletion; FakeLists and FirestoreLists refuse; ListDocs reads schemaVersion. Contract test in ListsTest (LIST-01.8 tag).

## Next (in order)
1. M2-80.2 item write refusals (ItemAdd/Save/Tick/Delete/Undo ReadOnly) in FakeItems and FirestoreItems, tests first.
2. M2-80.3 screens + strings en/da + goldens.
3. M2-80.4 emulator test, M2-80 status done (LIST-01.8 is already in docs/product/stories.md, added in M2-80.1 because the trace check needs it).

## Facts that save time
- Raw `./gradlew` hit maven 429s at first; retry works. A failing-test commit must still compile (pre-commit compiles), so add the API members first.
- LIST-01.8 is the next free acceptance id.
