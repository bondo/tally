# Handoff: M1-289, PR #1410 (branch m1/metrics-issue-289)

Delete this file in the PR's final commit.

## Goal
Fix round 1 of #1410: review comment 8012502456 (no blocker or major). Task row M1-289 in `docs/tasks.toml`.

## Done
- PR head d0cf8c4f, CI green on it; merges with `origin/main` without conflict. No fix started.

## Next (in order)
1. R1-03: failing-case test: `ledger-add` with no file and an unreadable state issue or metrics list exits 1, names it, ledger unchanged.
2. R1-01: failing test, then leave `incident` out of the copy rule in `build`; say the copy rule in ORCHESTRATION §6.
3. R1-02: metrics rows are batched on the metrics issue, never into a decision comment (ORCHESTRATION §3.3, orchestrator-state.md);
   also `PACING_HELP`, the calibrate text in ORCHESTRATION and the `check-archive --posted` docstring.
4. Nits if they fit: R1-04, R1-07 (add the line `see #1026` to the PR body), R1-08 (two `# trace: M1-289`). R1-05, R1-06: reviewer says defer.
5. Delete this file, full `scripts/verify.sh`, plain `git push`, refresh the PR body (round 1).

## Decisions made
- `merge_ready.py` stays untouched: `pretooluse_guard.py` pins its SHA-256. The label loop is in `agent_metrics.py`.
- A repeated identical `round` row in another block counts once (task text); one assertion in `test_round_rows.py` changed, the reviewer found it sound.

## Open findings
- R1-01, R1-02, R1-03 minor, open. R1-04 to R1-08 nit, open. Details and lines: comment 8012502456.

## Commands to resume
```
git fetch origin m1/metrics-issue-289 && git checkout m1/metrics-issue-289
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- Size: 500 counted before this file, which counts until deleted. The fixes add lines: they need a split, `big-pr` or matching cuts (not of tests).
- `verify.sh` takes about an hour: run it in the background, output to a file (no `| tail`). `scripts/lint_python.sh` and
  `scripts/test_ruff_format_chunk6.py` are quick and caught my two failures.
- A push that changes hook-suite inputs runs the hook tests in pre-push (about 6 to 10 minutes).

## Waiting on the owner
- none
