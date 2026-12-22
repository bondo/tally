# Handoff: M2-138, fix round 2 of PR #1241 (branch m2/state-issue-by-label-138)

Delete this file in the PR's final commit.

## Goal
M2-138 part 1: `merge_ready.find_state_issues` and the two read-only tools that use it. Only round 2's R1-03 is left.

## Done
- Code and tests: up to `af6650ba`. Full `scripts/verify.sh` passed there (123 steps ok, some skipped).
- Round 2 (comment 7949977495, range `fb902f2..af6650ba`): R1-01 and R1-02 fixed; R1-03 (minor) open.
- #1246 is merged (`5056c855`), so the M2-143 row is on `main`.

## Next (in order)
1. `git merge origin/main` (a merge commit; no rebase). `main` also changed `docs/tasks.toml`.
2. `docs/tasks.toml`, row M2-138.1: `depends_on = ["M2-138", "M2-143"]`. In its notes drop the "Depends on M2-143 too
   (PR #1246...) do not spawn before it is done." sentence. The sentences after it ("First needs ... SKILL.md to stop
   reading ... give it a check in scripts/orchestrator_skill.py ...") are outdated once M2-143 is on `main`: check the
   merged `SKILL.md`, then cut them down to match.
3. `python3 -I scripts/tasks.py validate`, `scripts/verify.sh`, delete this file, plain `git push`.
4. PR body: the review table for rounds 1 and 2 (`python3 -I scripts/round_rows.py --pr 1241 --table`) and the test
   evidence for the new head.
5. Full WORKER-RESULT as a comment on #1241 with the commit range.

## Decisions made
- Split: the gate, veto check and spawn message are M2-138.1 (size, and the skill had to change first).
- `spawn_msg.py` stays on the pointer until the gate moves: the approver posts where its message says.

## Open findings
- R1-03, minor, open, `docs/tasks.toml` row M2-138.1.

## Commands to resume
```
git fetch origin m2/state-issue-by-label-138 main && git checkout m2/state-issue-by-label-138
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- `scripts/verify.sh` takes about an hour here; the pre-push hook tests about 8 minutes.
- A stop hook does not let a turn end while `verify.sh` runs: wait in the foreground.
- The guard refuses `git checkout <file>` with uncommitted changes: undo with an edit.

## Waiting on the owner
- Nothing.
