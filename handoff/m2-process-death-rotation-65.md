# Handoff: M2-65 (branch m2/process-death-rotation-65)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M2-65 (docs/milestones/M2.md section 7, F13): create list and the item edit sheet survive rotation and process death. Split in two PRs (the whole was about 750 counted lines).

## Done
- This branch (PR 1071, draft): seeding helper, `CreateListSurvivalTest`, saved draft in `CreateListViewModel`, JVM tests. 394 counted lines. `scripts/verify.sh --fast` green.
- Branch `m2/process-death-rotation-65-item-edit` (pushed, no PR yet): everything of this one plus `ItemEditSurvivalTest`, `SheetSaving` and saved state in `ItemSheetViewModel`, JVM tests, and M2-65 set done in docs/tasks.toml. Its verify run was not repeated after the split.

## Next (in order)
1. After PR 1071 merges: rebase the item-edit branch onto main (the create-list commits drop out), check the counted size, open its PR, run `scripts/verify.sh --fast`.
2. Read the `ui` job result of PR 1071 and of the item-edit PR: the device tests have never run (no emulator in the session container). Expect to fix selectors (fields by index, radio checked state, `By.text` of the list and item) if they fail.

## Decisions made
- Device tests find dialog and sheet fields by their place among the EditText nodes, not by tag: dialog windows may not inherit `testTagsAsResourceId`.
- The draft is saved from a collector (`state.onEach`), not at each update, so the existing `state.update` lines stay as they are (the diff guard reads a rewritten line as a removed check setting).

## Facts that save time
- `scripts/verify.sh --fast` takes about 45 min here; run it in the background with the longest timeout.
