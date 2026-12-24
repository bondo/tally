# Handoff: M2-135.3 (branch m2/deletion-exemption-gone-135-3)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Remove the M2-144 deletion exemption (docs/tasks.toml, row M2-135.3).

## Done
- Failing tests first (55c9273), then the exemption removed from `pr_size.py`, `guards.sh` and `approve_facts.py` (330f832).
- Non-UTF-8 path test kept (7413f33). M2-144.1's note no longer says `guards.sh` pins the names.
- Deletion cases of the old class turned round in `WholeDeletionTests` (fc31041). The three rewritten ones fail with the exemption put back.
- Self-review (Opus verifier) of the code removal: no finding above nit; both nits are fixed. The turned-round tests are not yet reviewed.

## Next (in order)
1. Get the orchestrator's answer on the three lines below.
2. Delete the three cases that hold them, and `guard_with`, in `scripts/test_pr_size.py`; all 33 tests then pass (tried).
3. Set the row's status to `done` and delete this file.

## Decisions made
- Old tests are turned round, not dropped; nobody merges with guards red; no gate change in this PR (orchestrator, after the first block).
- A line stays only if a real assertion needs it; none is kept or rephrased only to satisfy the guard (orchestrator).
- Edit, stub, symlink, mode, directory, move and other-file cases are unchanged: they hold with or without the exemption.

## Open findings
- None from review.

## Commands to resume
```
git fetch origin m2/deletion-exemption-gone-135-3 && git checkout m2/deletion-exemption-gone-135-3
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- Without the three cases `guards.sh` prints exactly:
  `removed check setting: self.assertEqual(out.count("removed check setting: min_threshold = 80"), 2, out)`
  `removed check setting: for rel, also in (("gate.toml", "removed check setting: fail_under = 90"), ("big.txt", "")):`
  `removed check setting: self.check(1, ["fail_under = 90"])`
- A full `scripts/verify.sh` takes about an hour here: run it in the background with the longest timeout.

## Waiting on the owner
- How the three lines go, if the orchestrator passes it on (M2-135.3).
