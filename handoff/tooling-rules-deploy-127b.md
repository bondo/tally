# Handoff: M1-127 keyless rules deploy workflow (branch tooling/rules-deploy-127b)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M1-127 (docs/tasks.toml; owner decisions 7239676323 item 2 and 7242591575 on #399): a workflow that, on a push to `main` changing
`firebase/firestore.rules`, runs the rules tests, then in the `firebase-prod` environment deploys keylessly (WIF) with the pinned
firebase-tools and reads the released ruleset back. Names from #426 (M1-O19). Tooling env (TALLY_TASK=tooling).

## Done
- Split (orchestrator #59, §7.1; the unsplit work was about 615 counted lines), NOT stacked (§7.1, retro R3):
  - PR A = PR #434 (draft), branch `tooling/rules-readback-133` (task M1-133, row added, status done): `scripts/rules_readback.py`
    (Rules API read-back, stdlib only) and `scripts/test_rules_readback.py` (fake Rules API), wired into verify.sh and CI. ~220 lines.
  - PR B, this branch `tooling/rules-deploy-127b`, pushed as a BACKUP branch with no PR (owner OK in session, 2026-11-29), on top of
    PR A's head cd3fb19 (rebuild it from main after #434 squash-merges, then open the PR): `.github/workflows/rules-deploy.yml` (jobs `test` and `deploy`;
    only `deploy` has id-token: write and the environment), `scripts/check_rules_deploy.py` (freezes triggers, permissions, steps,
    with/env/working-directory, keys), `scripts/test_rules_deploy.py`, docs/milestones/M1.md R1 and R7, M1-127 depends_on + M1-133.
  - Both test-first (red commit, then green). actionlint and zizmor (also `--persona pedantic`) clean on the new workflow.
- The first pushed branch `tooling/rules-deploy-127` (a906361) has a gitleaks false positive (a 40-hex pin next to a version in the
  old handoff file); it is to be deleted. Never write a raw 40-hex sha into a handoff or doc again.

## Next (in order)
1. Done (owner OK given in this session): PR A pushed and opened as #434; this branch pushed as a backup. `origin/tooling/rules-deploy-127`
   is NOT deleted: `git push --delete` times out three times while the pre-push hook runs the full hook-test suite; the owner
   deletes it (GitHub branches page or an OK'd API ref delete). Run gitleaks 8.28.0 before every push.
2. After #434 squash-merges: merge main into this branch (a merge commit, never a rebase or force-push; the M1-133 commits are then
   already in main and drop out of the PR diff), check the diff against main is only PR B, then open PR B as a draft. Bodies: the task rows were
   added or changed for the split (owner decision 7239676323 item 1), PR B says "first real deploy waits for #426 (M1-O19); see #426"
   (no closing keyword). Verifier subagent (agents/prompts/verifier.md) on each diff before review.
3. PR B's final commit sets M1-127 `status = "done"` and deletes this file.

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
