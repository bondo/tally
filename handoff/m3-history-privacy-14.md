# Handoff: M3-14 (branch m3/history-privacy-14)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Privacy text en and da says what a list's history stores, who can see it and when it goes (row M3-14; M3.md H1 to H22).

## Done
- Sections 2, 3 and 7 in both files, with draft marks in the header and footer; self-review by a verifier, its findings applied.
- `scripts/verify.sh --fast` passed (about 24m30s) on the tree with the text; pushed. No full run (docs task).
- Checked #1573 up to head 6b6a620b: nothing there changes who reads the log or from when.

## Next (in order)
1. Wait for #1573 (M3-07) to be in origin/main (the orchestrator's note: no PR before that).
2. Check the text against the merged plan again (finding S2-02; who reads the log, and from when), then merge origin/main.
3. Set M3-14 to done in docs/tasks.toml, delete this file, `scripts/verify.sh --fast`, push, open the draft PR.
4. In the PR body: the text needs the approver and is not approved; local verify times; the points below.

## Decisions made
- The text is in the present tense, though nothing is built yet (row M3-14: it is in from the start). Implementer.
- Moves in "My order" are not mentioned: row M3-25.2 adds them. Implementer.
- M3.md H19 says a name goes when the list stops being shared, but its rule (a current member's changes from their
  joinedAt and historyFrom on) does not say so for a member still in the household. The text follows the first sentence.
  Worth a line in the PR body for the planner.

## Open findings
- none

## Commands to resume
```
git fetch origin m3/history-privacy-14 && git checkout m3/history-privacy-14
scripts/install-hooks.sh
scripts/verify.sh --fast
```

## Facts that save time
- The privacy markdown is a strict subset: `python3 -I scripts/build_site.py --out <new dir>` checks it.

## Waiting on the owner
- none
