# Handoff: M1-39.4 Edit your name in Account (branch m1/your-name-39-4)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M1-39.4 (docs/milestones/M1.md M1-39, AUTH-12, wireframe 43): Account's "Your name" row opens "Edit your name",
prefilled with the saved name, saved through M1-39.3's `ProfileRepository.rename` with a connection.

## Done
All code and tests are written and green locally, but the branch is 729 counted lines (adds + deletes, PNGs
excluded), above the 500 split threshold, so no PR is open: the split was reported to the orchestrator.
- e09e85b failing emulator test, efd37f1 `ProfileRepository.savedName()` over `usersDoc` (users doc name, live).
- 576ecb9 failing `YourNameViewModelTest`, 0a2b2de `YourNameViewModel` (+ `YourNameActions`, `NameEdit`).
- 7e0ee82 failing `YourNameScreenTest`, ce0535f the row and dialog (`YourNameDialog.kt`), header shows the saved name,
  `MainActivity` wiring, strings en/da, `YourNameDialogScreenshotTest`.
- The goldens are NOT on the branch: the pre-push guard refuses PNG changes without the `golden-update` label (only the
  orchestrator adds it, after a review round). A commit after ce0535f restores main's `AccountScreen_*` goldens and
  drops the new `EditName_*` ones. Re-record with `scripts/screenshots.sh record` once the label is on the PR.

## Next (in order)
1. Wait for the orchestrator's split decision. Proposed: part A = savedName (domain, Firestore, fake, emulator test) +
   `YourNameViewModel` and its test (~330 lines); part B = row, dialog, strings, MainActivity, Compose and screenshot
   tests, goldens (~400 lines).
2. Per part: open a draft PR from the template (draft body in the first session's scratchpad is lost; rewrite it),
   set the task's status done in docs/tasks.toml in the PR that finishes it.
3. Add task "home avatar letter from the saved name" (MainActivity `avatarInitial` uses Auth's displayName, so after a
   rename the letter can differ; for a password account it comes from the email).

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
