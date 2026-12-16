# Handoff: M2-54 release launch smoke (branch m2/release-launch-smoke-54)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Task M2-54 (docs/milestones/M2.md section 7, F7, F8): the `release-smoke` job installs a throwaway-signed copy of the R8 release APK on the emulator and passes only when the sign-in screen shows. Tooling env (`TALLY_TASK=tooling`), risk high: second reviewer, owner-only merge.

## Done (all pushed, all four commits green on the targeted checks, no PR opened yet)
- dcb8f4a4, 3e62a329: `scripts/release_launch.py` and `scripts/test_release_launch.py` (34 tests, fake adb, fake clock), wired into `verify.sh` (`release-launch-tests`) and the ci.yml `tasks` job.
- 48d105c9, 105985c4: the frozen `EXPECTED_JOB` in `scripts/check_release_smoke.py` (setup-python and PyYAML pin as `check_ci_hardening.py` requires, signing step, KVM step, emulator step pinned as in `ui`, timeout 45), the ci.yml job to match, its tests (47), `test_check_ci_hardening.py` (release-smoke now needs setup-python), PLAN.md section 4's release-smoke line, `docs/tasks.toml` M2-54 `status = "done"`.
- The signing step was run for real here against the local unsigned APK: signed, `apksigner verify` ok, the build output stays unsigned. The emulator launch itself has not run anywhere (no KVM here): its first run is CI's `release-smoke` job.

## Why there is no PR
The branch counts 695 lines (`scripts/pr_size.py`; tests count), above the 500 limit, so it must be split before its first review round (implementer prompt, ORCHESTRATION §7.1). The estimate in tasks.toml was about 350.

## Next (in order)
1. The orchestrator decides the split. Natural cut, both parts under 500:
   - Part A, about 450 lines: dcb8f4a4 + 3e62a329 (`release_launch.py`, its tests, the verify.sh step, the tasks-job step). It changes no job, so it merges first and alone.
   - Part B, about 250 lines: 48d105c9 + 105985c4 on top of A (the job, `check_release_smoke.py` and tests, `test_check_ci_hardening.py`, PLAN.md). Part B is the one that sets M2-54 `status = "done"`; Part A must leave it `todo` (the line is in 105985c4).
2. The split needs a task row for Part A or a `M2-54.1` style id in `docs/tasks.toml` with Part B depending on it.
3. Before the first push of each part: full `scripts/verify.sh` (tooling keeps the full run). Record its wall-clock time in the PR body.

## Decisions made
- `signin_email_button` (SIGN_IN_EMAIL_BUTTON_TAG) is the tag that proves the sign-in screen: it exists only there, and `startup_measure.py` already drives it.
- The crash check reads `logcat -d` after `logcat -c` before launch: a Java FATAL EXCEPTION whose `Process:` line names the package exactly, or a native `Fatal signal` of `(package)`. Another package, or one that has ours as a prefix, does not fail it.
- The password goes to keytool and apksigner by environment variable (`-storepass:env`, `--ks-pass env:`), never on a command line; the signed copy goes to `app/build/release-smoke/` (gitignored), the keystore to `$RUNNER_TEMP`.

## Open findings
- none (no review round yet)

## Commands to resume
```
git fetch origin m2/release-launch-smoke-54 && git checkout m2/release-launch-smoke-54
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- A full `scripts/verify.sh` takes over 30 minutes here and the Bash tool's background cap is 30 minutes: start it with `run_in_background` and the 7,200,000 ms timeout, and do not edit files while it runs (steps read ci.yml and docs).
- This environment's proxy denies `repo.gradle.org` and `firebase-public.firebaseio.com`. The first full run passed 104 steps and was cut off at the 30-minute cap inside `build`; it had no failure. A later `--fast` run (22 min) failed only `ci-hardening` (no setup-python) and `workflow-lint` (shellcheck SC2012, SC2155); both fixed in 105985c4 and their tests rerun green. A `--fast` rerun of the final head was stopped by me, not finished.
- `check_ci_hardening.py` requires setup-python plus the hash-locked PyYAML install in any job that runs `python3`, though `release_launch.py` is standard library only.

## Waiting on the owner
- none
