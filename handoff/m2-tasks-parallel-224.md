# Handoff: M2-224 (branch m2/tasks-parallel-224)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
The `tasks` CI job runs its script commands four at a time (#1207 comment 7973387338, proposal 6).

## Done
- Everything in the task, on this branch: runner `scripts/hooks/run_parallel.py`, `ci_jobs.expand`, the `tasks` job, the readers, the row (done).
- Verifier self-review: its blocker (hooks/test_tasks_wiring.py) and major (an early EOF in the list) are fixed; nits fixed too.
- Full `scripts/verify.sh` green at 9d83c306; after it, `tasks.py validate` moved to its own step and `main` was merged.

## Next (in order)
1. No PR is open: the counted size is about 1,010 without this file (ci.yml 289, runner and its tests 470), over the 500 split line and the 600 CI limit. The orchestrator decides.
2. With `big-pr`: open the draft PR with the body below, delete this file, post the WORKER-RESULT.
3. With a split, three PRs (two would leave the second at about 540): (a) `scripts/hooks/run_parallel.py` + `test_run_parallel.py`
   (about 480); (b) `ci_jobs.expand`, its form tests and the readers that call it, a no-op while ci.yml has no runner step (about 200);
   (c) the `tasks` job, the tests that need it and the row `done` (about 370). For (a), revert the rest on this branch with plain
   commits (no history rewrite); take (b) and (c) from this branch's commits.

## Open findings
- none

## Facts that save time
- A depth-1 clone with a file:// origin fails 4 commands (repo slug) and `test_yaml_load` (no libyaml here); neither is this change.

## PR body
### Scope
M2-224 (CI speed review, proposal 6, #1207): the `tasks` job runs its 94 script commands four at a time.

- One step of the job lists the commands; `scripts/hooks/run_parallel.py` (owner-only, like `ci.yml`) runs them. The list is the old `run:` lines, same commands, same order (compared by script against `origin/main`).
- Each command's output is one block of the log. A passing command is folded in a log group; a failing one is shown open and named again in the summary. A command that exits non-zero, is killed, runs over 600 s, cannot start or was never started fails the job, as do a cancelled run and an empty list.
- `ci_jobs.expand` reads exactly that step as one `run:` step per command, so no check of the job's commands changes its rule. Any other form of the step (`if:`, `continue-on-error`, `shell:`, `env:`, other options, a further command) is not expanded, and the checks then report the commands as missing.
- `verify.sh` has no runner to share: `step_launch` has no limit on how many run at once, and `run_hook_tests.py` only shards unittest files. `verify.sh` is unchanged.
- Native `parallel:` / `background:` steps were not used: the pinned actionlint 1.7.12 rejects them.

Only the `tasks` job of `ci.yml` changes.

### Shared files, ports and fixed paths
Looked for in two ways. Grep of every listed script for ports and fixed temp paths: the test servers bind port 0 and temp files come from `tempfile`. Then each command ran alone under `strace` (files opened for writing, created, renamed or removed; ports bound), in this checkout and in a depth-1 clone with `CI=true`, and every `git fetch` of the whole list was logged.
- No path is written by two commands. The only fixed-looking port differs from run to run (the OS gives it).
- One pair does share a file in CI: `tasks.py validate` fetches the base into the checkout and reads `.git/FETCH_HEAD`, and `test_merge_ready.py` runs a real `git fetch` in the same checkout. `tasks.py validate` therefore runs alone, in its own step before the list.
- Not changed here: that `test_merge_ready.py` fetches in the real checkout at all.

### Job time (MT1)
Before: median 205 s for the whole `tasks` job over 40 recent green CI runs (170 to 384 s). After in CI: no run yet. Same setup, before and after (this 4-core container, the same commands): **599 s one at a time, 278 s four at a time**.

### Test evidence
Full `scripts/verify.sh` at 9d83c306: `verify: all steps passed (some skipped)`, exit 0; the skipped step is `firebase-rules` (nothing it reads changed). After that head: the `ci.yml` step for `tasks.py validate` with its test, and a merge of `main`; on the merged head all 93 listed commands, `tasks.py validate` and the workflow and Python linters pass.

### Review rounds
| Round | Blocker | Major | Minor | Nit | Deferred | Verdict |
|---|---|---|---|---|---|---|

### Deferred follow-ups
none

### Screenshots
No UI change.

### Checklist
- [ ] Under ~400 changed lines: about 1,010. 289 of them are the `ci.yml` step lines becoming list lines, 470 the new runner and its tests.
- [x] No test disabled, no check weakened; every `// justified:` has a reason
- [x] Strings exist in English and Danish (none added)
- [x] Security rules changes have allow and deny tests (none)

🤖 Generated with [Claude Code](https://claude.com/claude-code)

https://claude.ai/code/session_013srDQjU4NU14aXX2YjWEAZ
