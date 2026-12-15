# Handoff: M2-34 (branch m2/share-list-34, split in two)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Share and stop sharing (VIS-02, VIS-04; wireframes 10, 12, 33). Full work was 578 counted lines, so split (§7.1).

## Done
- Part 1 (this branch, M2-34.1): `ShareListViewModel` + `ShareListViewModelTest` (failing-test commit 50844a8 first), `OpenListUiState.Loaded.mine` and `.household` + `OpenListViewModelTest` cases.
- Part 2 is complete locally on branch `m2/share-list-34-ui` (commit 357b1d0, based on the first commit; NOT pushed): `ShareListDialog.kt` (route + dialog + snackbar), menu entries in `OpenListScreen.kt` (ShareEntries), `OpenListRoute` snackbar/onShare, `MainActivity` wiring, strings en/da, `ShareListDialogTest`, tasks.toml M2-34 = done.

## Next (in order)
1. Wait for #933 (fixes UiNoRawValuesTest on main, bug #932); merge origin/main; push part 1; open draft PR.
2. After part 1 merges: new branch from main, `git checkout m2/share-list-34-ui -- app/src/main app/src/test/.../ShareListDialogTest.kt`, set M2-34 done, add a ShareList screenshot test (goldens need the `golden-update` label), delete this file, push, draft PR.

## Open findings
none

## Facts that save time
- Pre-push runs the unit tests: a failing-test-only commit cannot be pushed alone.
- detekt: OpenListScreen/ListMenu LongMethod 60 lines, MultipleEmitters (hence ShareEntries wraps a Column).
- Pre-commit takes minutes; run it in the background.
