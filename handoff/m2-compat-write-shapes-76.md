# Handoff: M2-76 compat 1 write shapes (branch m2/compat-write-shapes-76)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M2-76 (docs/tasks.toml, docs/TESTING.md section 10): every Firestore write the data layer sends is built by a pure builder, listed
as a shape, and equals the checked-in fixture `firebase/test/compat/compat-1.json`; a JVM test fails when they differ.

## Done (all on this branch, green: `:core:data:testDebugUnitTest`, detekt, spotless, `firebase-format`)
- Commit 1: compat-1 (hand-written from main's code before any refactor) and the failing tests (`core/data/src/test/kotlin/dk/bjarkebjarke/tally/data/shape`).
- Commit 2: the `Payloads.kt` file in the main shape package (User/Household/List/ItemPayloads, `NewItem`, `toFirestore`), `WriteShape.kt` there (model, `WriteShapes.all`),
  every call site moved to the builders (no behaviour change), `InlinePayloadTest` (scan: no payload built at a call site, no `FieldValue`
  outside `shape/`), `trace: M2-76` on 13 emulator test files (list below), docs/TESTING.md note, M2-76 `status = "done"`.
- Commit 3: fixture rendered the way Prettier lays it out (`npm run format:check` in firebase/ checks it).

## The problem: 1162 counted lines, above the 500 split line (CI guard fails above 600). Not pushed as a PR.
Counted: fixture 487 (Prettier expands it; JSON counts), WriteShape.kt ~296, Payloads.kt ~178, ShapeFixture.kt ~170, tests ~190, call sites ~100.
Proposed split (each about 400 to 450, each green on its own, compat-1 grows with each since nothing has shipped):
1. M2-76.1: model, fixture parse/render/diff, `WriteShapesTest` with its negative cases, the inline scan, and the `users` writes
   (UserPayloads, 6 writes, compat-1 started). Docs note.
2. M2-76.2: households, members, invites, removed markers (HouseholdPayloads, about 24 writes) and their call sites and emulator tags.
3. M2-76.3: lists and items (ListPayloads, ItemPayloads, `NewItem`, about 20 writes), their call sites and emulator tags; `status = "done"` for M2-76.
Each slice moves the call sites it owns and narrows the scan to sources it has moved; the last one makes the scan whole.

## Facts that save time
- Prettier (printWidth 100) must accept the fixture; `ShapeFixture.render` lays it out (fields inline when they fit, else one a line).
- `TALLY_WRITE_FIXTURE=compat-2 ./gradlew :core:data:testDebugUnitTest --rerun` writes the next fixture from the builders.
- The pre-push hook runs the unit tests, so a red test-first commit cannot be pushed alone: push after the code is green.
- Path templates in `WriteShapes` are listed by hand (not read from call sites); noted in docs/TESTING.md.
- Emulator tags `trace: M2-76` per builder (not run here, no emulator): userName/newUser ProfileEmulatorTest; memberName RenameEmulatorTest;
  household/ownerMember/userHousehold/joinMember HouseholdsEmulatorTest; invite/inviteCount InviteCapEmulatorTest (both shapes);
  removedMarker RemoveMemberEmulatorTest; ownerUid/role TransferOwnershipEmulatorTest; tombstone DeleteHouseholdEmulatorTest;
  list/listName/sharedWith ListsEmulatorTest; deleting ListDeleteEmulatorTest; nulled AccountListsEmulatorTest and FormerMembersEmulatorTest;
  item/stamp ItemsEmulatorTest; edit ItemsEmulatorTest (save); have/counts CountedItemsEmulatorTest; undo CountedItemsEmulatorTest.
  No emulator test sends the clear-a-year edit (`Sentinel.Delete`) as far as read; the slice that owns items should check and add one.
- Local `origin/main` was stale at first; `git fetch origin main` before `scripts/pr_size.py`.

## Waiting on the owner
- none
