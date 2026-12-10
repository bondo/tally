# Handoff: M1-FU guard burn-down (branch tooling/fu-guard-expansions, PR #767; and tooling/fu-guard-expansions-2, PR #768)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Split PR #767 (#282 + #283 + #284, CI `guards` red: 612 changed lines, limit 600) into two PRs, each well under 500 counted lines, neither depending on the other. Orchestrator #127 asked for it (message of 2026-12-10T01:33Z); the full `scripts/verify.sh` on both, plain pushes, one WORKER-RESULT comment on each PR. PR text only through the GitHub tools.

## Done
- #768 (draft, tooling/fu-guard-expansions-2 from main @232c89f): #282 only. Tests commit 5b16d9a (fail on main: 112 subtests), code 232c89f. Task row M1-223 (done). All hook tests OK (16m38s) before the push; pre-push green.
- #767: #282 guard code removed (e6c4c94), #282 tests moved to #768 (532209f), M1-222 row narrowed to #283/#284, main merged in. About 412 counted lines without this file.
- Checked: three-way merge of the two guard files equals the pre-split head (bd16e30) except (a) one adjacent-block conflict in `check_git` (keep both) and (b) `nw.us = getattr(w, "us", True)` in `brace_words` (#767's), which whichever PR lands second adds when it merges main. Both are in #768's body.

## Next (in order)
1. Split done: both PRs pushed with full verify runs and refreshed bodies, and both have their WORKER-RESULT comments. #767 @e33a9a5 (body test evidence: 26m59s; test-results-gate-tests needed a rerun after a Maven 429). #768 @232c89f (draft; 15m45s; nix-shell-live fails only in a git worktree and passes in a plain clone).
2. Review round 3 of #767 and round 1 of #768 start on these pushes: fix their findings on each branch (the #768 worktree is /home/user/tally-b, lost with the container: `git fetch origin tooling/fu-guard-expansions-2` and use a fresh clone or worktree).
3. Delete this file in the final commit of whichever PR is last; the second PR to land merges main and resolves the check_git conflict and the brace_words `us` line (see #768 body).

## Decisions made
- Cut is #283+#284 vs #282 (orchestrator's suggestion).
- R1-06/R2-06 and R1-07 were fixed in the PR rather than deferred (orchestrator asked: fix all).
- #768 carries R1-05, R2-05 and the self-review majors on unquoted option values, newline after an operator, innermost closer. #767 carries R1-01..R1-04, R1-06..R1-08, R2-01..R2-04, R2-06, R2-07.

## Open findings
- none open; round 3 starts on the split pushes.

## Commands to resume
```
git fetch origin tooling/fu-guard-expansions && git checkout tooling/fu-guard-expansions
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- The pre-push hook runs the whole hook-test suite (about 6-10 min): run `git push` in the background and read its log; it rejects a push while a test fails.
- Run one test file: `python3 -I -m unittest discover -s scripts/hooks -p test_guard_pathname.py` from the repo root.
- `scripts/lint_python.sh` enforces 160 columns (E501) on tests too.

## Waiting on the owner
- none
