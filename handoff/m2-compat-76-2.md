# Handoff: M2-76.2 lists and items write payloads as pure builders (branch m2/compat-76-2)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M2-76.2 = part 1b of the split of M2-76 (#159, #160; accepted order .2, .3, .4; .4 gets big-pr). A pure refactor, no behaviour change: list and
item payloads move into pure builders with their call sites and unit tests. No fixture, no scan (those are M2-76.3 and .4).
Test-first: a failing `PayloadsTest` additions first. A tests-only commit cannot pass the pre-commit hook (it compiles the tests), so use
one commit and note the red run (against stubs) in the PR body, or two commits with stub builders that detekt accepts (UnusedParameter
fails on empty stubs: use the parameters in the stub).

## Source (do not push to it)
Branch `m2/compat-write-shapes-76` (11854c1) holds all the finished work. `git show m2/compat-write-shapes-76:<path>` to read a file.
Take from it (it has no checkout of files with uncommitted changes: the PreToolUse hook blocks `git checkout`; use `git show ... > file`):
- `core/data/src/main/kotlin/dk/bjarkebjarke/tally/data/shape/Payloads.kt`: the `ListPayloads`, `ItemPayloads`, `NewItem` objects and the
  `ItemField.key` extension (with imports ListValidation, ItemBatch, ItemField, ItemFields). Main already has `UserPayloads`, `HouseholdPayloads`,
  `Sentinel`, `toFirestore` (M2-76.1). Fix the KDoc there if it names what is still missing.
- Call sites to move: `list/FirestoreLists.kt`, `list/FirestoreItems.kt` (remove its `NOW`, `stamp`, `value`, `key`, `years`, `CREATED_AT` stays, `FieldValue` import),
  `list/ItemCommits.kt` (`Payloads.stamp`, `counts`, `toFirestore()`; import `shape.key`), `list/ListUnshare.kt`, `list/FirestoreFormerMembers.kt`,
  `account/FirestoreAccountLists.kt` (line 96 flag and the `nulled` page: this one lives in the account package, easy to miss).
  After the move no list or item write is built inline in `core/data/src/main`; grep `FieldValue` and `mapOf(` near `.set(`/`.update(` to check.
  In the source branch the detekt limits forced: at most 11 functions an object, 5 parameters a function (hence `NewItem`).
- Unit tests: add to `core/data/src/test/kotlin/dk/bjarkebjarke/tally/data/shape/PayloadsTest.kt` (trace tag `// trace: M2-76.2`): each list and item
  builder's map, `edit` (name only, a cleared year gives `Sentinel.Delete`), `counts` for create, tick and delete batches, `item` with and without years.
  Assert exact values (R1-01 of #1054: no `shouldBeInstanceOf` for sentinels).

## tasks.toml (in this PR; main has no M2-76.x rows)
Add `M2-76.1` as `done` (merged in #1054), `M2-76.2` as `done` (this PR), `M2-76.3` (todo, depends_on M2-76.2) and `M2-76.4` (todo, depends_on M2-76.3),
all risk high, assignee implementer, notes naming the split (the texts are in `git show m2/compat-builders-76-1:docs/tasks.toml`, or the merged
#1054 commit's history; M2-76.3 = shape model, fixture reader, diff, Prettier renderer, in-test catalog, negative cases, about 360 lines;
M2-76.4 = WriteShapes catalog, compat-1.json (generated, big-pr by the orchestrator), builders-equal-fixture test, the scan of every call site,
`trace: M2-76` emulator tags, TESTING.md note, sets M2-76 done, about 930 lines). Update the parent M2-76 note: the parts add up to about 1900 lines, not 1650.
Bookkeeping from the #1054 review: add the split to `docs/milestones/M2.md` (table near line 218, as M2-20's row near 157 names its split).
Run `python3 -I scripts/tasks.py validate`.

## Later parts (for the next sessions)
- M2-76.3 and .4 reuse `ShapeFixture.kt`, `WriteShape.kt` (model and `WriteShapes` catalog), `WriteShapesTest.kt`, `InlinePayloadTest.kt` and
  `firebase/test/compat/compat-1.json` from the source branch. Facts: the fixture is laid out as Prettier leaves it (`ShapeFixture.render`);
  `Sentinel` now lives in Payloads.kt (remove the copy in the source `WriteShape.kt`); the catalog calls the builders with placeholders; path
  templates are by hand; 13 emulator files carry `trace: M2-76` (list in `git show m2/compat-write-shapes-76:handoff/m2-compat-write-shapes-76.md`);
  no emulator test sends the clear-a-year edit (`Sentinel.Delete`): .4 should check and add one (an emulator test cannot run in the cloud container).

## Commands to resume
```
git fetch origin m2/compat-76-2 && git checkout m2/compat-76-2
scripts/install-hooks.sh
scripts/verify.sh   # full run (about 45 min); the pre-push hook also runs checks, push in the background: it takes about 10 minutes
```

## Facts that save time
- Run Gradle checks with `./gradlew -q --console=plain spotlessApply :core:data:testDebugUnitTest :core:data:detektMain :core:data:detektDebugUnitTest`.
- `scripts/pr_size.py` after `git fetch origin main`; the part should be about 320 counted lines.
- Docs paths in markdown must exist (docs_check).
- Reviewer R1 of #1054 confirmed the 1a refactor field by field; do the same self-check for lists and items (old code at main before this PR).

## Waiting on the owner
- none
