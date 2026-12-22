# Handoff: M3-01, the M3 plan, PR #1299 (branch m3/plan)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Fix round 1 of the plan review (comment 7963955878 on #1299, 3 major, 9 minor, 1 nit): R1-02 to R1-13 now; R1-01 waits for the
owner. Role: `agents/prompts/planner.md`. Docs only: no product code, rules or protected file. Orchestrator #193: session_013srDQjBi6uBgM67LQVdeRe.

## Done
- Plan rewritten for the owner's answers (7960339699 items 3 and 4, 7960457991 item 1, 7959124518), head 437738db; `verify.sh --fast` passed on e5805661.
- The PR body says that one question is open. No finding is fixed yet.

## Next (in order)
1. R1-01: M3-O3 back to `todo` with the reviewer's question; section 4 says one question is open. **Hold H10 and ITEM-06.6** until the orchestrator sends the
   comment id of the answer on #1088. The planner's view: A (ask first) is right; "all my changes" did not settle it.
2. R1-02 to R1-13 (proposals below), then the consistency checks, push, PR body (also "For the owner"), WORKER-RESULT with the commit range, one line to #193.

## Proposals per finding (the previous planner agrees with all of them; nothing below is decided or written)
- **R1-02** H4 per field for an edit or a tick: drop the step only if another member's log has a later entry for that item and field, or the value is not the one I left
  (older versions write no entry). Undo of an add or a removal stays per item. This needs the other members' entries after my step, not only H3's window: one query per other
  member and Undo, only when `updatedBy` is not me or the item has entries of mine after it; add it to the reads in section 2 and to M3-16. Step 1 (M3-04) has
  no logs: compare the field with the value I left, and note each change by others that the open list's listener shows; its limit is what happened unseen. Named
  tests: (a) rename, Anna ticks, Undo; (b) tick, Anna unticks and ticks, rename, Undo twice. Change ITEM-06.3, M3-02, M3-04, M3-11, M3-17.
- **R1-03** Own entries can be deleted by a rule on the path uid alone (0 calls), so in batches far above 5. Add a budget per run and day kept on the phone, paged queries
  with a limit, a table row for deletes, and what AUTH-04.1 shows when it takes days. Weigh: account deletion removes the entries without waiting for all, the rest by whoever opens the list (H9's lazy path).
- **R1-04** Order: M3-12 (first new fixture), M3-13, M3-O6, M3-15. Reword H13 and M3-O6; compat-1's share and list delete are then below the floor.
- **R1-05** One rule: members read any other log only from `historyFrom` on, former members' too; only the creator reads and clears what is older. Then a member's lazy clean-up
  removes a former log only from `historyFrom` on. Check that this leaves the creator able to finish (`historyPrivate`). Deny test in M3-08.
- **R1-06** Say in section 5, M3-04's notes and the owner part: until M3-17 and M3-18, Undo after a conflict skips the other version.
- **R1-07** Split M3-15 (builders and fixture; ItemCommits), M3-17 (undo and redo; conflict steps and snackbar), M3-19 (rules; data with its message); a split point in the notes of M3-12 and
  M3-13. No M3 row is on `main` yet, so new ids are free; `tasks.py validate` wants a derived id (M3-15.1) directly below its parent.
- **R1-08** Read #1308 and #1309 again, drop the merged #1245, #1251 and #1269, and check the other PRs of the column: more may have merged. The numbers are also in the row notes.
- **R1-09** Return case: steps from before the current `joinedAt` do not count and may be deleted; the member doc has `joinedAt`. The reason is HH-05.3 and 7459231100 Q1.
- **R1-10** H10, M3-14 and the owner part: every household member, later ones too (OQ-16), can read who changed what since the share; the app shows a name only in a conflict.
- **R1-11** A process row for a recurring size check; tell the owner that a full database refuses everyone's new data.
- **R1-12** A step before M3-08: the range query on a real Firestore project, result in ADR 0005. The rules deploy there needs the owner's approval (M1-127), so it may need an owner row.
- **R1-13** M3-O6 cites H13; `step` was meant to mark which of H5's two Undo steps an entry is (`other` or `before`): define it; M3-O4 also approves the draft stories.

## Facts that save time
- Size: 517 counted lines without this file. `big-pr` is recorded (7963801578), but stay under 600: move text out rather than squeezing it. Rows cost 11 lines each.
- Storage formula and figures were checked by the reviewer. The probes (24 checks) were throwaway and are gone with the container; M3.md section 2 lists what they showed.
- The firebase default-deny harness reads the data-model block of PLAN 3: do not add the new paths there before M3-08's rules exist (M3-07's note says "at once": check the order).
- **Never run `git push` and `verify.sh --fast` side by side**: the container runs out of memory (it did once). Alone, a push takes 5 to 25 minutes and verify about 25. Run both in the background and wait.
- `gh api` only (no `gh pr`). End commits and the PR body with the attribution lines of your own session.
- Consistency checks worth repeating: the section 5 table against the rows (dependencies, risk, PR numbers), and every M3 acceptance line named by a row.

## Commands to resume
```
git fetch origin m3/plan && git checkout m3/plan
scripts/install-hooks.sh
python3 -I scripts/tasks.py validate && python3 -I scripts/trace_check.py check && python3 -I scripts/pr_size.py
```
