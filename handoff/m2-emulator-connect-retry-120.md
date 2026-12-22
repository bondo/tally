# Handoff: M2-120, PR #1214 (branch m2/emulator-connect-retry-120)

Delete this file before #1214 merges: a squash would put it on main.

## Done
- Round 3 fixes: e0c78f15 (R3-01), 31e5ad08 (R3-02, R2-01). Implementer stopped at about 30 % context.

## Next
1. Fix what the next review finds; delete this file in the PR's final commit.
2. Part B after the merge: row M2-120.3, branch m2/emulator-helpers-120-3 from main. The row's note has it all.

## Facts that save time
- Full verify.sh takes about 22 min: run it in the background with a 2 h limit.
- The command guard blocks inline code that names a process-file path, even when writing another file: use Edit.
