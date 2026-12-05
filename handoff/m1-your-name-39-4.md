# Handoff: M1-39.4 Edit your name in Account (branch m1/your-name-39-4)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M1-39.4 (docs/milestones/M1.md M1-39, AUTH-12, wireframe 43): Account's "Your name" row opens "Edit your name",
prefilled with the saved name, saved through M1-39.3's `ProfileRepository.rename` with a connection.

## Done
Split decided (orchestrator, decision 7441881513 on #593): part A then part B, each from main, sequential.
- The full implementation (A and B, goldens recorded locally and checked) is commit e3a7256 on this branch: the source
  for part B. Restore B's files from it with `git checkout e3a7256 -- <paths>`.
- This branch is part A (this session may push only to m1/your-name-39-4, so A is built here instead of a new
  `-39-4a` branch): savedName (e09e85b test, efd37f1 code), YourNameViewModel (576ecb9 tests, 0a2b2de code), and a
  commit that takes the UI files back to main's. New task M1-195 (home avatar letter) in docs/tasks.toml.

## Next (in order)
1. Part A: draft PR #615 open, self-review done (its 4 minors and 4 nits fixed, 9203996 and the next commit); review
   rounds next. It does not mark M1-39.4 done. Delete this file in A's final commit only if part B starts from a
   fresh session's brief; otherwise keep it until B.
2. Part B on the orchestrator's word, from main after A merges: from e3a7256 take `YourNameDialog.kt`,
   `YourNameScreenTest.kt`, `YourNameDialogScreenshotTest.kt`, and the AccountScreen, AccountScreenTest,
   AccountScreenScreenshotTest, MainActivity and strings (en, da) changes; put `YourNameActions` back (it was in
   YourNameViewModel.kt). Keep the test-first order: the failing Compose tests (from 7e0ee82) in a commit before
   the UI (from ce0535f). Push without PNGs; record goldens (`scripts/screenshots.sh record`) only after the
   `golden-update` label. B marks M1-39.4 done.

## Decisions made
- Saved name source: `ProfileRepository.savedName()` (not a `name` on `CurrentUser`: `HouseholdViewModel` re-follows
  on every `CurrentUser` change, so a rename would reset its state).
- A separate `YourNameViewModel`, so `AccountViewModel`/`AccountActions` stay as they are (#608 also touches Account).
- Messages (no connection, failed) are shown inside the dialog, which stays open with the typed name.
- Cancel while a rename runs cancels the coroutine (the Firestore write goes on); signing out closes the dialog.
- Field label and errors reuse create account's strings (same rules, wireframe 26).

## Open findings
- none (no review round yet)

## Commands to resume
```
git fetch origin m1/your-name-39-4 && git checkout m1/your-name-39-4
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- Dialog goldens capture `onAllNodes(isRoot())[1]` (the dialog's own window); the wiring check wants all five variants
  per screen name (en/da x light/dark + da_light_font200).
- detekt: ReturnCount max 2, MatchingDeclarationName (a file with one class must be named after it).

## Waiting on the owner
- none
