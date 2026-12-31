# Handoff: M3-15.3.2 / PR #1962 (branch m3/history-compat-forms-15-3-2)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
The other forms in which the app sends the history's writes, each with a narrowed rule that fails it, and the old shape of a list without a history. `docs/milestones/M3.md` H5, H7, H9, H13, H18; `docs/TESTING.md` section 10.

## Done
- PR #1962, a draft with the label `test:upgrade`. Code head before this file: `699cfdc`. Row M3-15.3.2 is already `done` in `docs/tasks.toml`.
- `88c64a6` the forms, `9ea28a3` the old shape, `4eae4c8` the self-review's findings, `699cfdc` round 1. A failing test is committed before each (`2fd99a3`, `09574fa`, `d8277ed`, `3a42ccd`).
- Full `scripts/verify.sh` on `699cfdc`: all steps passed, 2,941 firebase tests among them.
- Round 1 (R1-01, R1-02, R1-03, S1-01): all fixed; the second reviewer confirms it in round 2.

## Next (in order)
1. Fix S2-01 and S2-02 (comment 8267450948; it holds a patch the reviewer tried, about 4 lines more). I have not run that patch: check it against H5 and `StackFold.kt` first. Test-first: the new `NARROWED` rows in a commit of their own, red, then the forms.
2. Look for a round 2 comment of the first reviewer. There was none when I wrote this.
3. Correct the PR body, under "Review rounds": "Only a Redo with step other names a Redo; the patch also sent a plain one, which the app never does." This is wrong, and it was my mistake: I left that write out of round 1's patch because of it. S2-01 shows the case. The same claim is in my WORKER-RESULT 8267246860. The comment "The second Redo of a conflict names the first (H5)" in `compat.ts` goes with the patch.
4. In the PR body also refresh the review table (`python3 -I scripts/round_rows.py --pr 1962 --table`), the size and the test evidence.
5. Full `scripts/verify.sh`, delete this file, push, post the WORKER-RESULT, and send the orchestrator (`session_013srDQhxXpNn5gkqnNdupnx`) one line with the head.

## Decisions made
- The old shape stays in this PR, at about 540 to 550 counted lines without the `big-pr` label; stay well under 600, where the CI guard fails (orchestrator, round 1). The PR body says why.
- `compat-1` to `compat-9` are frozen: no line changes (orchestrator).
- Left as it is, and said in the PR body: "as an Undo" of an add names an entry of a rename, as the rule only asks that the entry exists (implementer, from the self-review).

## Open findings
- S2-01, minor, open, `firebase/test/compat.ts:579`: no form has a Redo without a step that names a Redo, nor a late step that names a Redo; the app sends both.
- S2-02, nit, open, `firebase/test/compat.ts:556`: the restore with step other names an Undo of a rename; the app's names the removal or its Redo.

## Still unproven
- `OldShapesEmulatorTest.aListWithoutAHistoryOpensAndTakesItsStartALogAndATickWithItsEntry` has not run anywhere. These containers have no `/dev/kvm`, and CI's `ui` job skips a draft, so its first run comes when the PR is marked ready. The merge should wait for it. It compiles, and both reviewers sent the same writes with the JS SDK under the real rules: allowed.

## How the tables work
- `FORMS` (`firebase/test/compat.ts`): a form is a row next to "as its actor" for each group it names. `world` is laid over the scenario's documents (`undefined` drops a field, `null` the document); `values` replaces what a write sends (`undefined` drops the field); `adds` holds fields the fixture's write does not have. Two forms may share a name when they have different groups.
- A group with alternatives (`.entry` and `.entry.mine`, `.entry.step`) runs once for each. A form with values or adds skips an alternative that it changes nothing of.
- Another type than the fixture's: leave the field out in `values` and give it in `adds` (`base: null`).
- `after` always copies the item's write of the batch, so give the item's value. `dataOf` refuses a value in `after/`, and added fields in a map or on the item of an entry. `before` is given in the entry (`before/name`).
- `NARROWED` (`firebase/test/compat-run.test.ts`): each pair of form and group needs exactly one row, else "every form names groups ..." fails. The narrowed rule must fail that form's rows and no other row of the groups it lists, so a new form can break the rule of another one (this happened twice). `onEntry(form, to, condition, groups)` adds a condition to the entry rule, where `entry`, `list`, `lid` and `log` can be used.
- That test needs no emulator work, so it is the quick red: `-t "every form names"`.

## Commands to resume
```
git fetch origin m3/history-compat-forms-15-3-2 && git checkout m3/history-compat-forms-15-3-2
scripts/install-hooks.sh
cd firebase && npm ci --ignore-scripts
npx jest test/compat-run.test.ts -t "every form names"     # no emulator, seconds
npx firebase emulators:exec --only firestore --project demo-tally "npx jest test/compat-run.test.ts -t 'a late'"
```
For parts side by side give each its own emulator: copy `firestore.rules` and a `firebase.json` with other ports (firestore, hub, logging; ui off) to a directory outside the repository, and add `--config <that>/firebase.json`. Three at once fit in memory when no Gradle runs. Times that way:
- all history rows of `NARROWED` with the form and compat-9 tests, in three parts: 1 min 40 s;
- the whole `compat-run.test.ts` (211 tests), in three parts: 4 min 30 s.

`scripts/verify.sh`, full: 27 min when the mutation step is up to date; 87 min in a fresh container, of which mutation is 51. Run it in the background. Run `./gradlew --stop` before it and no emulators beside it: the first time the kernel killed the Gradle daemon for lack of memory in `unit-tests`. If that happens again, run that step alone on the same commit: `./gradlew -q --console=plain testDebugUnitTest :core:domain:test` (about 9 min).

## Facts that save time
- The guard takes a string that starts with `"!` and a letter for a disabled test: write `entry.after.have == false`, not `!entry.after.have`.
- The pre-commit hook runs detekt with types, so Kotlin that does not compile cannot be committed, not even as a failing test.
- A push with Kotlin in it runs the unit tests in the hook, up to 9 minutes when they are not up to date.
- `git diff origin/main` shows other PRs once `main` has moved: use `git diff origin/main...HEAD`.

## Waiting on the owner
- none
