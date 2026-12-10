# Handoff: M2-11 / PR #783 (branch m2/rules-list-delete-11)

Delete this file in the PR's final commit (squash merge keeps it off `main`).
Write it when the context hook reminds you (60% of a 1M window, 40% of a 200k one; hard stage 70% / 60%), commit it, and end the session. The next session starts from this file.

## Goal
Two-phase list delete in the Firestore rules (M2 plan L4, PLAN 3.1 Update list shape 4 and "Delete list, items", see #208). Draft PR #783.

## Done
- 9cd2821: failing tests in `firebase/test/list-delete.test.ts`.
- 9b5f60f: the rules (shape 4, `deletesList`, `deleting()`, flagged `deletesItem`, `!deleting` in `writesItemTo` and shape 3), plus the model, fuzz templates, 8 mutants and the ADR 0002 rows.
- c0e4fea: M2-11 set to `done` in `docs/tasks.toml`; a test comment fixed.
- Round 1 fix: R1-02 deny rows (kind, createdBy, createdAt, schemaVersion). Each was shown to fail under its own weakened `hasOnly`.
- Round 1 fix: R1-01. `getAfter(list)` moved into the counted operand of `deletesItem`. The ADR row, the test comment and the moved mutant were updated.

## Next (in order)
1. Wait for round 2 (a fresh reviewer). Fix what it finds.
2. Before ready: refresh the PR body (review table, test evidence), then delete this file in the final commit.

## Decisions made
- Rename and share/unshare stay allowed while a list is deleting. PLAN does not forbid them, and the self-heal unshare (M2-14) needs them.
- A repeat flag (`updatedAt` only) is allowed, since shape 1 allows it anyway.
- No extra mutants for the deleting path or `deleting()`: they make the rules stricter or change them both ways (PR body), and `list-delete.test.ts` kills both.

## Open findings
- R1-01 minor, fixed (see Done).
- R1-02 minor, fixed (see Done).

## Commands to resume
```
git fetch origin m2/rules-list-delete-11 && git checkout m2/rules-list-delete-11
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- Run one rules test file: `cd firebase && npx firebase emulators:exec --only firestore --project demo-tally "npx jest test/list-delete.test.ts"`.
- To run only some mutants, add `-t '<name regex>'` to jest over `test/fuzz-mutants-{0,1,2}.test.ts`.
- A full `scripts/verify.sh` takes about 35 min. Run it with `run_in_background` and wait on its pid. The 30-min background limit can kill a wrapping shell before the summary line, but the step logs stay in `/tmp/tally-verify/`.
- Run `git fetch origin main` before verify: guards diff against `origin/main`, and a stale copy gives a false "screenshot references changed" failure.
- Firestore rules ignore an error in an unused function argument, but ADR 0002 (e) shows the argument's calls are still charged.

## Waiting on the owner
- none
