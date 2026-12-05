# Handoff: M6-03 Play internal workflow (branch m6/play-internal-03)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M6-03 (docs/tasks.toml notes are the spec, owner decision 7436548042 on #582): .github/workflows/play-internal.yml builds the
upload-key-signed AAB on each merge to main and uploads it to the Play internal track; off until set up; frozen by a check script.

## Done
- 8c8d368: failing tests (test_check_play_internal.py; play-internal cases in test_rules_deploy.py and test_check_debug_apk.py),
  wired into verify.sh and the CI tasks job.
- 9621c9b: the workflow, scripts/check_play_internal.py, the two cross-workflow exemptions (check_rules_deploy.play_problem,
  check_debug_apk.ALLOWED_ELSEWHERE), README section "Play internal track". All three test files pass; actionlint and zizmor clean;
  gitleaks 8.28.0 clean on origin/main..HEAD.
- No PR opened: the diff is 598 counted lines (limit 500, ORCHESTRATION §7.1). Reported to the orchestrator with a split proposal.

## Next (in order)
1. Wait for the orchestrator's split decision. Proposal: part A on this branch = build job, gate, manual one-day artifact, check of
   the build job, debug-apk exemption, README (about 450 lines); part B (new task, new branch) = upload job, its freeze and the
   rules-deploy exemption with tests (about 150 lines), recoverable from 9621c9b.
2. Then: open the draft PR from the template, full scripts/verify.sh once, verifier subagent (agents/prompts/verifier.md),
   M6-03 status = "done" in docs/tasks.toml, delete this file, WORKER-RESULT comment and send_message to the orchestrator.

## Decisions made
- No setup-gradle in play-internal.yml (no cache in a release build; `--no-build-cache`), so zizmor's cache-poisoning audit has nothing to flag.
- The AAB artifact is kept one day whenever the build is on (the upload job needs it on a push too); name carries run number and attempt.
- auth with `create_credentials_file: false` and only the androidpublisher scope.
- actions/download-artifact pinned to v8.0.2 (9000827ccba6bdab643e8b6fd33ac0654aef8333, from git ls-remote).

## Open findings
- none (no review round yet)

## Commands to resume
```
git fetch origin m6/play-internal-03 && git checkout m6/play-internal-03
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- check_rules_deploy.py forbids id-token and the auth action in every other workflow, check_debug_apk.py forbids
  GOOGLE_SERVICES_JSON in every other workflow: both needed an exemption for play-internal.yml.
- Count lines with `git diff --numstat origin/main` (refresh origin/main first: the local ref can be stale).

## Waiting on the owner
- M6-O5 to M6-O10 (setup); nothing blocks the code.
