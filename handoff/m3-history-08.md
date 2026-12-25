# Handoff: M3-08 (branch m3/history-08)

Delete this file in the PR's final commit.

## Goal
M3-08: the rules for the start of a list's history, its log documents and who finds them (docs/tasks.toml row; PLAN 3.1, the History rows;
M3.md H7, H8, H10, H13, H15). The entries are M3-08.1; closing and deleting logs, and the share, are M3-09.

## Done
- Branched from 19ad313e, the head of #1573 (M3-07). No PR yet. Red commit first: ce175281.
- `firestore.rules`: shape (6) of `updatesList`, `makesLog`, `findsLogs`, the `/history/{log}` match (get, list, create).
- `history-log.test.ts` (allow and deny tests), rows in `model.ts`, templates `list: history`, `log: make`, `log: read` in `fuzz.ts`, their
  variants pinned in `fuzz.test.ts`, 14 mutants in `fuzz-mutants.ts`, case numbers renewed. PLAN 3: the path of a log and `historyFrom`.
- Self-review (verifier subagent): no blocker or major, 2 minors and 6 nits; all fixed but the row's `done`, which is step 3 below.
- Scratch mutation pass on `history-log.test.ts`: 25 of 25 weakened versions of the new rules fail a test.
- Full `scripts/verify.sh` on 83af104f, 76m16s: `verify: all steps passed (some skipped)` (skipped, inputs unchanged: `hook-tests` and the Gradle gate tests); `firebase-rules` 349s (2,238 of 2,238), `mutation` 1786s. Only this file changed since.

## Next (in order)
1. Wait until the orchestrator writes that #1573 is in main; open no PR before that.
2. Merge main (a merge commit). #1573 is squashed, so its files can conflict: take main's text plus this branch's lines. With #1575: keep both
   shapes in `updatesList` ((5) the order, (6) the history) and in `model.ts`, both paths in the PLAN 3 block, both matches under
   `/lists/{lid}`, and in `fuzz.ts` all templates in `ITEMS`, with N in `ITEMS[item - N]` = 32 minus its length (21 here, 20 with the order template).
   Then `cd firebase && npm run renew-fuzz-cases` (4 minutes) and commit `fuzz-cases.json`.
3. Set M3-08 to `done` in docs/tasks.toml, run the full `scripts/verify.sh`, delete this file, open the draft PR with the template filled in,
   then the review rounds.

## Decisions made
- `ALICE`'s own open log stays readable to her by uid on a list made again under the id of a deleted one: PLAN 3.1 accepts it. Tested.
- The spike's block (`history-try.rules`, `history.test.ts`) stays until M3-09: its looser rules for the logs count only in that test.
- No test closes a log: that is denied now and allowed by M3-09, so the deny test changes other things only.

## Open findings
none (no review round yet)

## Commands to resume
```
git fetch origin m3/history-08 && git checkout m3/history-08
scripts/install-hooks.sh
cd firebase && npm ci --ignore-scripts && npx firebase emulators:exec --only firestore --project demo-tally "jest test/history-log.test.ts"
scripts/verify.sh
```

## Facts that save time
- Size: 497 counted lines against the head of #1573 without this file, 499 with the tasks row, before #1575: count again after the merge.
- A mutant's text must not start with `"!` (the guard reads it as a disabled test) and must occur once in the rules, also after #1575.
- A second emulator beside a running one needs its own `port` and `websocketPort` in firebase.json, else every test fails at the start.
- The full verify takes about an hour here; the last step, `mutation`, is most of the end.

## Waiting on the owner
none
