# Handoff: M2-121 / PR #1225 (branch m2/ui-job-scope-121)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M2-121: the `ui` job skips the emulator on a PR that cannot affect it (finding T-04 on #1207). PR #1225 is otherwise done; it now
conflicts with `main` and needs a merge, then a recheck and a new approver record (orchestrator #185,
`session_013srDQgC38C8fnrZ7geo5YL`, 2026-12-22).

## Done
- Implementation, self-review and review round 1 fixes; round 2 `ready_nits_only`, nothing open. Head `9be84de7` before this file.
- Full `scripts/verify.sh` passed at `9be84de7` (2417 s). PR body has the round table and test evidence.
- The merge is NOT started: the previous implementer was at about 31% context, so it handed off.

## Next (in order)
1. `git merge origin/main` (merge commit; never rebase or force-push). Checked against `fb902f27`: the one conflict is in
   `scripts/test_check_ui_emulators.py`; `docs/tasks.toml` and `docs/PLAN.md` merge cleanly.
2. Resolve so both sides stay: keep the whole `test_the_emulator_is_skipped_only_on_the_scripts_own_skip` test with its
   `# trace: M2-121` comment (HEAD), then `main`'s `def test_verify_sh_must_run_the_check(self) -> None:`. `main` made this file
   mypy `--strict` (#1220), so add `-> None` to the M2-121 test too and run `./scripts/lint_python.sh`.
3. Run `python3 -I scripts/test_check_ui_emulators.py` and `python3 -I scripts/test_ci_scope.py` (the latter takes about 3 min).
   `main` also changed Gradle files: `EmulatorInputs` fails if they now name a file in a safe folder. At `fb902f27` they name one
   only in comments, which the scan skips.
4. Full `scripts/verify.sh`, then plain `git push`. Delete this file in that push.
5. Refresh the PR body's test evidence (new head, run time) and post a WORKER-RESULT on #1225 naming the conflict resolution.

## Decisions made
- A skipped run still does the setup steps; only the emulator step has the `if:` (implementer, stated in the PR body).
- Self-review nit left as is: a path glued to a short flag (`-fscripts/a.py`) is not seen by the input scan.

## Open findings
- none

## Commands to resume
```
git fetch origin m2/ui-job-scope-121 main && git checkout m2/ui-job-scope-121
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- `verify.sh` takes 40 to 47 min here: start it in the background with a 7200000 ms timeout (the 1 h limit cut one run off).
- The pre-push hook runs the hook tests (about 6 to 25 min) because `scripts/` changed: push in the background.
- One cold run of `warnings-gate-tests` failed on a plugin download through the proxy and passed on the next run.

## Waiting on the owner
- nothing
