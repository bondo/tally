# Handoff: M2-10 counted item writes and the 2,000-item cap (branch m2/items-counted-10)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Firestore rules for the counted item writes (Update list shape 3, Items "Counted writes") and the 2,000-item cap:
docs/tasks.toml M2-10, docs/milestones/M2.md L2 and L8, PLAN 3.1 Update list and Items rows.

## Done
- d64745d: failing tests (items.test.ts helpers send counted batches; new "Counted writes" block).
- 5109373: rules (`updatesList(lid)` shape 3, `countsChange`, `counts`, `createsIn`, `flipsIn`, `deletesItem`), fuzz
  model rows, item templates, seven new mutants, ADR 0002 (e) row, task status done.
- Targeted runs green: items.test.ts, lists/sharing/rules tests, fuzz.test.ts; the 13 item and counted mutants found on seed 1.

## Next (in order)
1. Full `scripts/verify.sh`, push, open the draft PR (label area:security-rules), body from the PR template.
2. Record the item mutants' reach (seeds 1 to 3) in the fuzz-mutants.ts comment.
3. Review rounds: fix every finding above nit; WORKER-RESULT on the PR.

## Decisions made
- The #199 trap control uses an uncounted item update: a counted delete reads the list after the batch, so the trap
  cannot allow a list-doc delete until M2-11; that delete stays a deny test (implementer, this PR).
- "Two items in one batch" is tested as two counted item changes with one list update (counted by 2, or a create and a
  delete counted as no change); an uncounted rename of another item next to a counted write is not denied (the counts
  stay a recount; PLAN 3.1 asks the client, not the rules, to keep counted batches to the counted change).

## Open findings
- none yet

## Commands to resume
```
git fetch origin m2/items-counted-10 && git checkout m2/items-counted-10
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- Targeted emulator run: `cd firebase && npx firebase emulators:exec --only firestore --project demo-tally "npx jest test/items.test.ts"`.
- Mutant subset: add `-t 'Item|Items|Counted|Counter'` to a jest run of the three fuzz-mutants-*.test.ts files.
- Each mutant's `from` must occur exactly once in the rules (fuzz-mutants.ts checks it).

## Waiting on the owner
- none
