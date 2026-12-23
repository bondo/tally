# Handoff: M2-208 / PR #1388 (branch m2/play-wait-no-runner-208)

Delete this file in the PR's final commit (it counts towards the size limit until then).

## Goal
Fix round 1 of #1388 (release area, tooling environment `TALLY_TASK=tooling`), merge `main`, stay at 500 counted lines or below.

## Done
- The change itself, reviewed at bc64f5da: full `scripts/verify.sh` green there (134 steps, 2,162 s), 498 counted lines.
- Round 1 read, **no fix started**: the running implementer was at 35 % context (limit 30 %).

## Next (in order)
1. `git merge origin/main` (merge commit). One conflict, in `docs/BRANCH-PROTECTION.md` section 4, two neighbouring lines: keep our end of the
   `Only guards.yml re-runs` bullet ("... re-run that run; its last job, `play-wake`, starts the Play upload (M2-208).") and `main`'s longer
   `Up to date is not required` bullet (with "One exception (owner decision 7985666043, M2-205) ...").
2. Failing tests first, in `scripts/test_check_play_internal.py`, class `Wiring` (through `problems(root)`, so they also cover the wiring):
   - S1-02: `play-wake:` renamed in the copied `guards.yml` gives a problem naming `guards.yml`. It passes on the code of today, so prove
     it with the mutant `wake_problems(` for `out += wake_problems(` and say so in the commit.
   - R1-01 / S1-03: a `slow.yaml` with `pull_request` and push to `main` in the root must be flagged; it is not today.
   - The list form `on: [push, pull_request]` must give a problem line; today it is a `TypeError`. The string form (`on: push`) must not crash.
3. The fix in `scripts/check_play_internal.py`: read `*.yml` and `*.yaml` in `problems()`; turn a list or string `on:` into a mapping in `wake_problems()`.
4. S1-01, words only: in `README.md` (Play internal track) replace "re-run the job `play-wake`" by: run `play-internal` by hand on `main` with
   the commit's full sha in the field `commit` (the `green` job checks it like any wake, and no CI queue is touched). Add to
   "Re-run failed jobs on the red run": only when no CI or Guards run on `main` is waiting, a re-run cancels the waiting one.
   The notices in `scripts/play_ci_green.py` (`refuse()`, and "its job play-wake starts this again") and the PR body's Known limits
   (the bullet about a failed wake) give similar advice: check them too.
5. Nits, cheap: R1-03 comment in `play-internal.yml` line 14 ("Manual runs and runs for a given commit share it"); R1-02 PR body only: an
   estimate of how much `play-wake` lengthens a run on `main` (R1-02 has queue times of 12 to 68 minutes at a busy time).
   S1-02 also suggests a newer claimed commit with run number 8 in `AtMostOnce.MAIN` (catches the mutant `> run_number + 1`).
6. `python3 -I scripts/pr_size.py` (500 or below without this file), full `scripts/verify.sh`, delete this file, push, refresh the PR body
   (review table: `python3 -I scripts/round_rows.py --pr 1388 --table`; the test evidence), post the WORKER-RESULT with the commit range.

## Decisions made
- Not `workflow_run` (the pinned zizmor refuses it, no ignores), not a schedule (`*/30` really runs every 3 to 8 hours), not
  `concurrency.queue: max` (the pinned actionlint rejects the key). The commit input is untrusted and checked against the API. (implementer; PR body)
- `play-wake` is no required check; `test_firebase_ts.py` and `test_ci_scope.py` allow it by name. (implementer)

## Open findings
- R1-01 minor open `scripts/check_play_internal.py:286`; S1-01 minor open `README.md:26`; S1-02 minor open `scripts/test_check_play_internal.py:281`
- R1-02, R1-03, S1-03 nits open (S1-03 is the same as R1-01)

## Commands to resume
```
git fetch origin m2/play-wait-no-runner-208 && git checkout m2/play-wait-no-runner-208
scripts/install-hooks.sh
python3 -I scripts/test_check_play_internal.py; python3 -I scripts/test_play_ci_green.py; python3 -I scripts/check_play_internal.py
scripts/verify.sh
```

## Facts that save time
- Size: 498 now, so the fixes need cuts elsewhere. Candidates: the long module docstrings, doubled asserts in the new tests.
- Lines are at most 160 characters (ruff); one task id per `# trace:` tag.
- A push takes about 7 minutes (hook tests), a full verify 36 to 55. Do not edit files while verify runs. Start one verify log per run.
- The guard hook refuses `git checkout <file>` with uncommitted changes (commit first) and linter calls with `$` in the arguments.
- Read-only try against the real API: `GITHUB_OUTPUT=<file> GITHUB_REPOSITORY=bondo/tally GITHUB_REF=refs/heads/main GITHUB_SHA=<main head>
  PLAY_COMMIT=<sha> python3 -I scripts/play_ci_green.py`.
- M2-206 moves the slow jobs into a file of their own: it goes into `AWAITED` and ends with `play-wake`.
