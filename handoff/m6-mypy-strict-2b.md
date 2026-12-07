# Handoff: M6-05.1.2.2 (branch m6/mypy-strict-2b)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
mypy --strict step 2b: annotate hooks/context_guard, hooks/prepush_scope, hooks/test_gitenv_isolation, test_pit_task, test_warnings_gate, hooks/run_hook_tests; one 12-flag section each in mypy.ini (docs/tasks.toml M6-05.1.2.2).

## Done (local only: the push is refused, nothing is on the remote)
- 9c2c833 test first: STRICT_MODULES lists the six modules (fails before the code commit).
- c58da52 annotations, six mypy.ini sections, unused type: ignore dropped in hooks/test_gitenv_hostile_config.py, M6-05.1.2.2 done, row M6-05.1.2.2.1 added.
- 4c05490 merge of origin/main.
- `scripts/verify.sh --fast` passed on c58da52; mypy, test_lint_python (32 tests) and tasks.py validate pass after the merge.

## Next (in order)
1. Owner/orchestrator decision on the guard false positive below.
2. Push (plain `git push`), open the draft PR, post WORKER-RESULT on it.

## Decisions made
- None.

## Open findings
- The pre-push guard (scripts/guards.sh, "Lowered or removed thresholds") refuses the push: `guard: removed check setting: def run_fixture(self, test_source, threshold, task=":fakes:pitest"):`. The line only gains annotations (scripts/test_pit_task.py:104); the keyword `threshold` is a parameter name, and the guard keys a removed line by its whole text, so any edit of that line counts as a removal. It is the only line flagged.

## Commands to resume
```
git fetch origin m6/mypy-strict-2b; git checkout m6/mypy-strict-2b   # only if it is on the remote; else the local commits above are lost with the container
scripts/install-hooks.sh
scripts/verify.sh --fast
```

## Facts that save time
- verify.sh --fast takes about 30 minutes here (gradle without a daemon); run it in the background with a 2 h timeout, output to a file.
- The same guard will hit any later step that annotates a line naming threshold, error, fatal, etc.

## Waiting on the owner
- The decision named above (a guards.sh change, a ruling that this line may change, or test_pit_task moved to a later step).
