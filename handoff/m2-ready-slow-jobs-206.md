# Handoff: M2-206 (branch m2/ready-slow-jobs-206)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Step 1 result: how `main` runs in PR B (M2-206.1)
One `ci.yml` run on a push to `main`: a job `slow` (`name: slow`, `if: github.event_name == 'push'`,
`uses: ./.github/workflows/ci-slow.yml`); `ci-slow.yml` triggers on `pull_request` (with `ready_for_review`) and `workflow_call`;
`ci.yml` drops `ready_for_review`. One commit, one queue.

| Question | Answer | Source |
|---|---|---|
| `play_ci_green.py`, `play-internal.yml` | no change: the called jobs are in the `ci.yml` run and its conclusion | read in the script; that a caller's run covers called jobs is assumed |
| Timeout rule | the caller may have no `timeout-minutes`: exempt for exactly that mapping | run: pinned `actionlint` rejects the key |
| Check names | `slow / <job>` on `main`, plain names on a PR (where the required checks are read); a skipped check `slow` on a PR | community reports, not GitHub's docs (docs.github.com does not resolve here) |
| "Every `ci.yml` job is a required check" | holds: the tests read the slow jobs back into one file, without the caller | tests |
| `github.event_name` in the called jobs | the caller's (`push`), so the draft `if` is true on `main` | search summary of the docs, not read directly |
| Caller's `env` | not passed: `ci-slow.yml` has its own, held equal to `ci.yml`'s | community reports |
| Concurrency | own group `ci-slow-<ref>`; the same group as the caller would cancel or deadlock | search summary of the docs |
| **Workflow linters** | **breaks**: `./` passes `actionlint` 1.7.12 and fails `zizmor` 1.32.0 (`self-repository`, low, exit 12); `$/` the reverse | run here |

Asked the orchestrator (message of this session): (a) keep `./` and disable that one `zizmor` rule in a config file
(recommended; a suppression, needs a yes), (b) `$/` and wait for an `actionlint` release, (c) two queues (rejected before).

## State
PR A is on the branch: `scripts/ci_jobs.py`, the checkers, their tests. Left: the two rows, full `scripts/verify.sh`, verifier
self-review, push, draft PR, then delete this file and mark M2-206 done.
