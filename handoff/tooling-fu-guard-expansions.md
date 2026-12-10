# Handoff: M1-FU guard burn-down (branch tooling/fu-guard-expansions, PR #767)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Split PR #767 (#282 + #283 + #284, CI `guards` red: 612 changed lines, limit 600) into two PRs, each well under 500 counted lines, neither depending on the other. Orchestrator #127 asked for it (message of 2026-12-10T01:33Z); the full `scripts/verify.sh` on both, plain pushes, one WORKER-RESULT comment on each PR. PR text only through the GitHub tools.

## Done
- #767 @e10aacf: all of #282, #283, #284 implemented test-first; review rounds 1 and 2 fixed (R1-01..R1-08, R2-01..R2-07 all `fixed`); full verify.sh green at e10aacf (10m29s).
- Task row `M1-222` in docs/tasks.toml (done) covers all three; M1-221 is #766's, M1-223 is free for the second part.

## Next (in order)
1. Cut along the issues: **PR A (stay on #767, tooling/fu-guard-expansions) = #283 + #284**; **PR B (new branch tooling/fu-guard-expansions-2 from main, draft PR) = #282**. They do not depend on each other (check: B's tests must pass on main + B alone, A's on main + A alone; run them).
2. Part B (#282, about 200 lines): in `scripts/hooks/pretooluse_guard.py`: `Word.us`, the `uq` flag in `lex`, `Cmd.maybe`/`Cmd.scoped` and their lexer setting (`dbl`, `ended.maybe`, the newline carry), `SCOPE`/`update_scope` (incl. `coproc`/`time`) and its call in `check_command_string`, `record_var(..., scoped)` and its two callers, `GIT_VALUE_OPTS`, `unexpanded_word` and its call in `check_git`, the `us` copies in `expand`/`check_simple`/`brace_words`. Tests: `scripts/hooks/test_guard_unevaluated.py` whole, plus the edits in `test_guard_hardening.py` (`FOO=x; git push $FOO`), `test_guard_hardening3.py` and `test_guard_round1.py` (old allow cases moved to deny). New docs/tasks.toml row `M1-223` (done) for #282; PR body `Closes #282`, and say which round 1-2 findings it carries: R1-01? no. B carries R1-05, R2-05 (coproc/time), and the self-review majors on unquoted option values, newline after an operator, innermost closer.
3. Part A (#283 + #284) stays on #767: remove the #282 hunks above with a normal commit (no force-push, no history rewrite), keep `test_guard_runners.py`, `test_guard_pathname.py` and the edits for brace/glob/tilde/shopt/GLOBIGNORE/su -s. A carries R1-01..R1-04, R1-06, R1-07 and R2-01..R2-04, R2-06 (R1-02 su -s is #283; R1-01/R2-01 brace work, R2-02 glob, R1-03/R2-03 shopt are #284). Narrow M1-222's row notes to #283/#284 and both PR titles and bodies (A: `Closes #283`, `Closes #284`; B: `Closes #282`). The record of every fix stays in the commits already on #767.
4. How to build B: `git switch -c tooling/fu-guard-expansions-2 origin/main`, then `git checkout tooling/fu-guard-expansions -- scripts/hooks/test_guard_unevaluated.py scripts/hooks/test_guard_hardening.py scripts/hooks/test_guard_hardening3.py scripts/hooks/test_guard_round1.py` and copy the #282 hunks of pretooluse_guard.py by hand (the file interleaves the three parts; `git diff origin/main tooling/fu-guard-expansions -- scripts/hooks/pretooluse_guard.py` shows them). Test-first order is lost by a copy: commit the tests first (they fail on main), then the code, so the history still shows it.
5. Run the full `scripts/verify.sh` on each, plain `git push` (pre-push runs the hook tests, about 6-10 min; run it in the background and check the log), §7.6 2(e) check before each push, then one WORKER-RESULT comment on each PR (new head, which findings each carries). Delete this file in the final commit of whichever PR is last.

## Decisions made
- Cut is #283+#284 vs #282 (orchestrator's suggestion): #282 is the smallest self-contained part (lexer flags, scope tracking, git value options), and its code does not touch the glob/brace/protection code. Sizes estimated: B about 200, A about 400 changed lines.
- R1-06/R2-06 and R1-07 were fixed in the PR rather than deferred (orchestrator asked: fix all).

## Open findings
- none open at e10aacf; round 3 not started (it starts on the split pushes).

## Commands to resume
```
git fetch origin tooling/fu-guard-expansions && git checkout tooling/fu-guard-expansions
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- The pre-push hook runs the whole hook-test suite (about 6-10 min): run `git push` in the background and read its log; it rejects a push while a test fails, so a failing-test commit cannot be pushed alone.
- Run one test file: `python3 -I -m unittest discover -s scripts/hooks -p test_guard_pathname.py` from the repo root (the DoS timing tests in it take a few seconds).
- `scripts/lint_python.sh` enforces 160 columns (E501) on tests too.
- Wall-clock tests (brace and glob work) use a 10 s bound and pass in about 7 s total per file.

## Waiting on the owner
- none
