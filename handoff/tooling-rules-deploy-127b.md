# Handoff: M1-127 keyless rules deploy workflow (branch tooling/rules-deploy-127b)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M1-127 (docs/tasks.toml; owner decisions 7239676323 item 2 and 7242591575 on #399): a workflow that, on a push to `main` changing
`firebase/firestore.rules`, runs the rules tests, then in the `firebase-prod` environment deploys keylessly (WIF) with the pinned
firebase-tools and reads the released ruleset back. Names from #426 (M1-O19). Tooling env (TALLY_TASK=tooling).

## Done
- Split (orchestrator #59, §7.1; the unsplit work was about 615 counted lines), NOT stacked (§7.1, retro R3):
  - PR A = PR #434, squash-merged (95a1dcc), branch `tooling/rules-readback-133` (task M1-133, row added, status done): `scripts/rules_readback.py`
    (Rules API read-back, stdlib only) and `scripts/test_rules_readback.py` (fake Rules API), wired into verify.sh and CI. ~220 lines.
  - PR B, this branch `tooling/rules-deploy-127b` (main merged in after #434): `.github/workflows/rules-deploy.yml` (jobs `test` and `deploy`;
    only `deploy` has id-token: write and the environment), `scripts/check_rules_deploy.py` (freezes triggers, permissions, steps,
    with/env/working-directory, keys), `scripts/test_rules_deploy.py`, docs/milestones/M1.md R1 and R7, M1-127 depends_on + M1-133.
  - Both test-first (red commit, then green). actionlint and zizmor (also `--persona pedantic`) clean on the new workflow.
- The first pushed branch `tooling/rules-deploy-127` (a906361) has a gitleaks false positive (a 40-hex pin next to a version in the
  old handoff file); the owner deleted it. Never write a raw 40-hex sha into a handoff or doc again.

## Next (in order)
1. Done: PR A #434 (M1-133) squash-merged as 95a1dcc on 2026-11-29; main merged into this branch (bc1aebc, a merge commit);
   `origin/tooling/rules-deploy-127` deleted by the owner. PR B is this branch as a draft PR (see the WORKER-RESULT comment on it).
2. Review rounds on PR B: fix every finding above nit (or dispute with a reason), minors of about 30 lines or fewer too. Run gitleaks
   8.28.0 before every push; plain push only.
3. PR B's final commit sets M1-127 `status = "done"` in docs/tasks.toml and deletes this file.

## Decisions made
- Two jobs, so jest, the emulator and the test dependencies never run with an OIDC token available (least privilege).
- No npm cache in either job (cache poisoning; deploys are rare). No pip install in the deploy job (read-back is stdlib only).
- Fork guard `!github.event.repository.fork` instead of a repository name (scripts never name the repo, M1-85).
- `token_format: access_token` on the auth step: firebase-tools uses the credentials file, the read-back uses the token output.

## Open findings
- none (no review round yet)

## Commands to resume
```
git fetch origin tooling/rules-deploy-127b && git checkout tooling/rules-deploy-127b
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- firebase-tools 15.36.0 `deploy --only firestore:rules` calls Service Usage (`ensure` firestore.googleapis.com, with
  x-goog-user-project) before deploying: lib/deploy/firestore/prepare.js and lib/ensureApiEnabled.js. A 403 there fails the deploy;
  `requirePermissions` (firebase.projects.get) and `getDatabase` swallow a 403. So the service account of M1-O19 needs more than
  roles/firebaserules.admin; reported to the orchestrator for #426.
- firebase-tools uploads the ruleset file with name `firestore.rules` (the firebase.json path) and the default database release is
  `cloud.firestore`.
- google-github-actions/auth v3.0.0 (2025-08-28, node24); the pin is in .github/workflows/rules-deploy.yml.
- Local `main` is stale; count lines with `git diff --numstat origin/main`.

## Waiting on the owner
- M1-O19 (#426)
